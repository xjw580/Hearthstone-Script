package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 恶魔饲料的刷新排期、喂食与补货
 * @author 肖嘉威
 * @date 2026/12/2 18:11
 */
internal object TavernDemonFodder {
    const val cardId = "BG35_150t"
    private val counts = listOf("TAVERN_FODDER_NEXT_1", "TAVERN_FODDER_NEXT_2", "TAVERN_FODDER_NEXT_3")

    fun isFood(id: String?) = id == cardId || id == "${cardId}_G"

    fun tracker(entities: Collection<EntitySnapshot>, player: EntitySnapshot) = entities.singleOrNull {
        it.cardId == "BG35_150pe" && it.cardType == CardTypeEnum.ENCHANTMENT && it.zone == ZoneEnum.PLAY &&
                it.attachedEntityId == player.id
    }

    fun imported(tracker: EntitySnapshot?): Map<String, String> {
        if (tracker == null) return emptyMap()
        return listOf("2", "3", "2889").mapIndexed { index, tag ->
            counts[index] to (tracker.tags["TAG_SCRIPT_DATA_NUM_${index + 1}"] ?: tracker.tags[tag] ?: "0")
        }.toMap()
    }

    fun schedule(machine: ResolutionMachine, playerId: Int, effect: Effect.ScheduleDemonFodder) {
        val player = machine.work.freeze().player(playerId) ?: throw RequiredInformation(
            "player:$playerId",
            "缺少恶魔饲料的玩家"
        )
        for (tag in counts.take(effect.refreshes)) machine.work.set(
            player.ref, tag,
            Math.addExact(player.number(tag) ?: 0, effect.count)
        )
    }

    fun carry(work: ResolutionState, player: SimEntity, fighter: SimEntity) {
        for (tag in counts) fighter.number(tag)?.let { work.set(player.ref, tag, it) }
    }

    fun advance(work: ResolutionState, playerId: Int): Int {
        val player = work.freeze().player(playerId) ?: throw UnsupportedMechanic("缺少刷新酒馆的玩家")
        if (counts.none { it in player.tags }) return 0
        for ((index, tag) in counts.withIndex()) {
            work.set(player.ref, tag, counts.getOrNull(index + 1)?.let(player::number) ?: 0)
        }
        return player.number(counts.first()) ?: 0
    }

    fun demons(machine: ResolutionMachine, recruit: RecruitState): List<SimEntity> {
        val state = machine.work.freeze()
        val player = requireNotNull(state.player(recruit.playerId))
        val query = machine.query(AbilityContext(state, player.ref, recruit.playerId))
        return machine.work.zone(recruit.playerId, "PLAY").filter { entity ->
            entity.tags["CARDTYPE"] == "MINION" && (entity.number("DORMANT") ?: 0) == 0 &&
                    query.matches(RuleCondition.HasRace(EntitySelector.Ref(entity.ref), CardRaceEnum.DEMON))
        }
    }

    private fun feed(machine: ResolutionMachine, food: SimEntity, eaters: List<SimEntity>): AbilityContext {
        val index =
            if (eaters.size == 1) 0 else machine.randomOutcome(List(eaters.size) { 1.0 }, "吞食恶魔饲料的友方恶魔")
        val eater = eaters[index]
        val context = AbilityContext(machine.work.freeze(), food.ref, requireNotNull(eater.controllerId))
        TavernShop.consumeFood(machine, context, eater.ref, food, if (food.cardId == "${cardId}_G") 2 else 1, false)
        return context
    }

    fun feedScheduled(machine: ResolutionMachine, source: SimEntityRef, count: Int) {
        val work = machine.work
        val rule = machine.rules[cardId] ?: throw UnsupportedMechanic("缺少恶魔饲料的卡牌定义")
        repeat(count) {
            val recruit = requireNotNull(work.recruit)
            val ref = work.newReference()
            val tags = EffectExecutor.generatedDefaults + rule.baseTags + mapOf(
                "CONTROLLER" to recruit.shopkeeperId.toString(),
                "ZONE" to "PLAY", "ZONE_POSITION" to (TavernShop.goods(work.freeze(), recruit).size + 1).toString(),
                "CREATOR" to recruit.actionId(source).toString()
            )
            work.replace(SimEntity(ref, cardId, tags, races = rule.baseRaces))
            TavernShopBonuses.stock(machine, ref, emptySet())
            AuraResolver.refresh(work, machine.options.skipUnsupported)
            feed(machine, work.entity(ref), demons(machine, recruit))
        }
    }

    fun feedInShop(machine: ResolutionMachine): Boolean {
        val recruit = machine.work.recruit ?: return false
        val food = machine.work.zone(recruit.shopkeeperId, "PLAY")
            .firstOrNull { isFood(it.cardId) && it.tags["SILENCED"] != "1" }
            ?: return false
        val eaters = demons(machine, recruit)
        if (eaters.isEmpty()) return false
        val context = feed(machine, food, eaters)
        TavernRefresh.refillMinion(
            machine,
            context,
            requireNotNull(machine.work.recruit),
            requireNotNull(food.position)
        )
        return true
    }
}
