package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.PlayerId

/**
 * 结束战斗时应交还原招募随从的使命进度。
 */
data class TavernMissionProgress(
    /**
     * 计数型使命还需完成的数量。以一次性条件触发的使命为 null。
     */
    val remaining: Int?,
    /**
     * 使命是否已经完成并结算奖励。
     */
    val completed: Boolean,
)

/**
 * 酒馆双方结束招募时复制到本场战斗的引用与编号边界。
 */
class TavernCombatOrigins internal constructor(
    references: Map<PlayerId, Map<SimEntityRef, SimEntityRef.Generated>>,
    warband: Collection<SimEntityRef>,
    /**
     * 本场战斗中新生成的实体可使用的首个编号。
     */
    val firstEntityId: GeneratedEntityId,
    /**
     * 本场战斗中新生成的能力和附魔可使用的首个编号。
     */
    val firstAbilityId: AbilityInstanceId,
    recruitPools: Map<PlayerId, TavernPool> = emptyMap(),
) {
    private val referencesByPlayer = frozenMap(references.mapValues { frozenMap(it.value) })
    private val poolsByPlayer = frozenMap(recruitPools)
    internal val warband: Set<SimEntityRef> = java.util.Set.copyOf(warband)

    /**
     * 从指定玩家原招募分支的引用查找其战斗引用。双方可以有相同的原始实体编号。
     */
    fun references(playerId: PlayerId): Map<SimEntityRef, SimEntityRef.Generated> = referencesByPlayer[playerId].orEmpty()

    /**
     * 返回指定玩家结束招募时的共享卡池快照，供战斗中的奖励筛选候选。未观测到时返回 null。
     */
    fun pool(playerId: PlayerId): TavernPool? = poolsByPlayer[playerId]
}

/**
 * 使用双方结束招募时的阵容打开独立战斗会话。
 * friendly 和 opponent 应为同一轮中不同玩家执行 EndRecruit 后的 MAIN_CLEANUP 状态。
 * 两份状态须使用本次传入的规则。战斗复制实体具有新的模拟引用，双方保留原玩家编号。
 * 使用这两个玩家编号执行 [SimulationAction.TavernCombat]；随从伤亡及战斗中的属性变化只写入返回的会话。
 * @author 肖嘉威
 * @date 2026/12/2 01:26
 */
fun SimulationService.openTavernCombat(
    friendly: SimulationState, opponent: SimulationState, rules: RuleSet, options: SimulationOptions = SimulationOptions(),
): SimulationOpenResult {
    val builder = CombatRoster(maxOf(friendly.nextAbilityId, opponent.nextAbilityId))
    val sides = listOf(friendly, opponent)
    val players = sides.map { it.recruit?.playerId }
    if (players.any { it == null } || players.distinct().size != 2 || sides.any { it.step != "MAIN_CLEANUP" })
        return SimulationOpenResult.Unsupported(SimulationIssue("TAVERN_COMBAT_PARTICIPANTS", "战斗需要两名不同玩家已结束招募的状态"))
    val games = sides.map { state -> state.entities.values.singleOrNull { it.tags["CARDTYPE"] == "GAME" } }
    val turns = sides.mapIndexed { index, state ->
        state.turn ?: games[index]?.number("TURN") ?: return SimulationOpenResult.PendingInformation(
            InformationRequest("tavern:turn:${players[index]}", "需要参战玩家 ${players[index]} 本次招募的全局回合数"))
    }
    if (turns[0] != turns[1]) return SimulationOpenResult.Unsupported(SimulationIssue("TAVERN_COMBAT_TURN", "双方的招募回合不同"))
    val turn = Math.incrementExact(turns[0])
    val game = SimEntityRef.Generated(builder.nextEntityId++)
    val gameTags = games.firstOrNull { it != null }?.tags.orEmpty() + mapOf("CARDTYPE" to "GAME", "BACON_IN_COMBAT_PHASE" to "1",
        "STEP" to "MAIN_START_TRIGGERS", "NEXT_STEP" to "MAIN_ACTION", "TURN" to turn.toString(), "ENTITY_ID" to game.id.toString())
    builder.entities[game] = SimEntity(game, null, gameTags)
    for ((index, state) in sides.withIndex()) {
        val recruit = requireNotNull(state.recruit)
        if (state.player(recruit.playerId) == null || state.entities.values.count {
                it.zone == "PLAY" && it.controllerId == recruit.playerId && it.tags["CARDTYPE"] == "HERO"
            } != 1)
            return SimulationOpenResult.PendingInformation(InformationRequest("tavern:player:${recruit.playerId}", "需要参战玩家实体和场上英雄"))
        builder.add(state, recruit, games[index]?.ref, game)
    }
    // 两份独立状态中的相同入场序号无法决定跨玩家的先后，留给结算器在顺序影响结果时查询。
    val duplicateOrders = builder.entities.values.mapNotNull { it.enteredOrder }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val entities = builder.entities.mapValues { (_, entity) ->
        if (entity.enteredOrder in duplicateOrders) entity.copy(enteredOrder = null) else entity
    }
    val state = friendly.copy(entities = entities, step = "MAIN_START_TRIGGERS", currentPlayerId = players.first(),
        turn = turn, nextEntityId = builder.nextEntityId, nextAbilityId = builder.nextAbilityId,
        auraContributions = builder.auras, recruit = null, authorizedTrades = emptyList())
    val warband = entities.values.filter { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" }.map { it.ref }
    val pools = sides.mapNotNull { side ->
        val recruit = requireNotNull(side.recruit)
        recruit.pool?.let { recruit.playerId to it }
    }.toMap()
    state.tavernCombatOrigins = TavernCombatOrigins(builder.references, warband, builder.nextEntityId, builder.nextAbilityId, pools)
    return SimulationOpenResult.Opened(create(state, rules, options))
}

private class CombatRoster(var nextAbilityId: Long) {
    val entities = linkedMapOf<SimEntityRef, SimEntity>()
    val references = mutableMapOf<PlayerId, Map<SimEntityRef, SimEntityRef.Generated>>()
    val auras = mutableListOf<AuraContribution>()
    var nextEntityId = 1L

    fun add(state: SimulationState, recruit: RecruitState, oldGame: SimEntityRef?, game: SimEntityRef.Generated) {
        val refs = mutableMapOf<SimEntityRef, SimEntityRef.Generated>()
        if (oldGame != null) refs[oldGame] = game
        fun ref(old: SimEntityRef) = refs.getOrPut(old) { SimEntityRef.Generated(nextEntityId++) }
        val ids = mutableMapOf<Long, Long>()
        fun id(old: Long) = ids.getOrPut(old) { nextAbilityId++ }
        val included = state.entities.values.filter { entity ->
            if (entity.tags["CARDTYPE"] == "PLAYER") entity.number("PLAYER_ID") == recruit.playerId
            else entity.controllerId == recruit.playerId && entity.zone in combatZones &&
                    entity.tags["CARDTYPE"] !in buttonTypes && BattlegroundsActions.buttonKind(entity.cardId) == null
        }
        val combatRefs = included.mapTo(mutableSetOf()) { it.ref }
        for (entity in included) {
            val tags = entity.tags.toMutableMap()
            for (tag in entityLinks) entity.number(tag)?.takeIf { it > 0 }?.let { value ->
                tags[tag] = ref(recruit.reference(value)).id.toString()
            }
            val newRef = ref(entity.ref)
            if ("ENTITY_ID" in tags) tags["ENTITY_ID"] = newRef.id.toString()
            if (tags["CARDTYPE"] == "MINION" && entity.zone == "PLAY") tags["NUM_ATTACKS_THIS_TURN"] = "0"
            val enchantments = entity.enchantments.map {
                EnchantmentInstance(id(it.id), it.source?.let(::ref), it.definition, it.acquiredOrder, it.assignedStats)
            }
            val abilities = entity.abilities.map {
                it.copy(id = id(it.id), owner = newRef, source = it.source?.let(::ref), enchantmentId = it.enchantmentId?.let(::id))
            }
            entities[newRef] = entity.copy(ref = newRef, tags = tags, abilities = abilities, enchantments = enchantments)
        }
        for (aura in state.auraContributions) if (aura.target in combatRefs)
            auras += AuraContribution(id(aura.abilityId), ref(aura.source), ref(aura.target), aura.modifiers)
        references[recruit.playerId] = refs
    }

    private companion object {
        val combatZones = setOf("PLAY", "HAND", "DECK", "SECRET")
        val buttonTypes = setOf("GAME_MODE_BUTTON", "MOVE_MINION_HOVER_TARGET", "GAME")
        val entityLinks = setOf("CREATOR", "ATTACHED", "CARD_TARGET", "HERO_ENTITY", "HERO_POWER_ENTITY", "1646",
            "ADDITIONAL_HERO_POWER_ENTITY_1", "4029", "LAST_AFFECTED_BY")
    }
}
