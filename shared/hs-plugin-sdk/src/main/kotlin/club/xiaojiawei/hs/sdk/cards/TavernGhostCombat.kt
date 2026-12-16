package club.xiaojiawei.hs.sdk.cards

private const val ghostHeroId = "TB_BaconShop_HERO_KelThuzad"

/**
 * 判断实体是否为酒馆轮空战斗中的克尔苏加德。
 */
val SimEntity.isTavernGhostHero: Boolean
    get() = cardId == ghostHeroId && tags["CARDTYPE"] == "HERO"

/**
 * 使用出局玩家末次招募的阵容和手牌，打开存活玩家对克尔苏加德的战斗。
 *
 * friendly 为本轮结束招募的存活玩家，lastRecruit 为出局玩家结束招募或完成淘汰结算时的原招募分支。
 * 用双方的原玩家编号执行 [SimulationAction.TavernCombat]。结算后仅存活方可执行 [SimulationAction.NextRecruit]。
 * activeTrinkets 为已确认在本场幽灵战斗中生效的原饰品实体引用。末次招募有已装备饰品但本场状态未知时，请求补充。
 *
 * @author 肖嘉威
 * @date 2026/12/2 02:34
 */
fun SimulationService.openTavernGhostCombat(
    friendly: SimulationState,
    lastRecruit: SimulationState,
    rules: RuleSet,
    options: SimulationOptions = SimulationOptions(),
    activeTrinkets: Set<SimEntityRef>? = null,
): SimulationOpenResult {
    val recruit = lastRecruit.recruit
    val owner = recruit?.let { lastRecruit.player(it.playerId) }
    if (recruit == null || owner == null || friendly.recruit?.playerId == recruit.playerId ||
        lastRecruit.step != "MAIN_CLEANUP" && !(lastRecruit.step == "FINAL_GAMEOVER" && owner.tags["PLAYSTATE"] == "LOST")
    ) return SimulationOpenResult.Unsupported(
        SimulationIssue(
            "TAVERN_GHOST_ROSTER",
            "幽灵战斗需要另一位已出局玩家的末次招募阵容"
        )
    )
    val turn = friendly.turn ?: friendly.entities.values.singleOrNull { it.tags["CARDTYPE"] == "GAME" }?.number("TURN")
    ?: return SimulationOpenResult.PendingInformation(
        InformationRequest(
            "tavern:turn:${friendly.recruit?.playerId}",
            "需要存活玩家本轮的全局回合数"
        )
    )
    val owned = lastRecruit.entities.values.filter { it.controllerId == recruit.playerId }
    val formerHeroZone = if (lastRecruit.step == "FINAL_GAMEOVER") "GRAVEYARD" else "PLAY"
    val formerHero = owner.number("HERO_ENTITY")?.let(recruit::reference)?.let(lastRecruit::entity)
        ?.takeIf { it in owned && it.tags["CARDTYPE"] == "HERO" && it.zone == formerHeroZone }
        ?: owned.singleOrNull { it.tags["CARDTYPE"] == "HERO" && it.zone == formerHeroZone }
        ?: return SimulationOpenResult.PendingInformation(
            InformationRequest(
                "tavern:ghost-hero:${recruit.playerId}",
                "需要出局玩家最后使用的英雄实体"
            )
        )
    val trinkets = owned.filter {
        it.tags["CARDTYPE"] == "BATTLEGROUND_TRINKET" && it.zone == "PLAY" &&
                it.cardId !in setOf("BG30_Trinket_1st", "BG30_Trinket_2nd")
    }.mapTo(mutableSetOf()) { it.ref }
    if (activeTrinkets == null && trinkets.isNotEmpty()) return SimulationOpenResult.PendingInformation(
        InformationRequest("tavern:ghost-trinkets:${recruit.playerId}", "需要确认克尔苏加德本场生效的饰品：$trinkets")
    )
    if (!trinkets.containsAll(activeTrinkets.orEmpty())) return SimulationOpenResult.Unsupported(
        SimulationIssue("TAVERN_GHOST_TRINKETS", "指定的幽灵饰品必须来自该玩家末次招募的已装备饰品")
    )

    val excluded = owned.filter {
        it.tags["CARDTYPE"] == "HERO_POWER" ||
                it.tags["CARDTYPE"] == "BATTLEGROUND_TRINKET" && it.ref !in activeTrinkets.orEmpty()
    }.mapTo(mutableSetOf()) { it.ref }
    val entities = lastRecruit.entities.toMutableMap()
    for (entity in owned) {
        val attachment = entity.number("ATTACHED")?.takeIf { it > 0 }?.let(recruit::reference)
        if (entity.ref in excluded || entity.tags["CARDTYPE"] == "ENCHANTMENT" && (attachment == formerHero.ref || attachment in excluded))
            entities.remove(entity.ref)
    }
    entities[formerHero.ref] = SimEntity(
        formerHero.ref, ghostHeroId, mapOf(
            "CARDTYPE" to "HERO", "ZONE" to "PLAY", "CONTROLLER" to recruit.playerId.toString(),
            "PLAYER_ID" to recruit.playerId.toString(), "BACON_IS_KEL_THUZAD" to "1", "CANT_BE_DESTROYED" to "1"
        )
    )
    entities[owner.ref] = owner.copy(
        tags = owner.tags + mapOf(
            "PLAYSTATE" to "PLAYING",
            "HERO_ENTITY" to recruit.actionId(formerHero.ref).toString()
        ) - setOf("HERO_POWER_ENTITY", "1646", "ADDITIONAL_HERO_POWER_ENTITY_1", "4029")
    )
    val ghost = lastRecruit.copy(
        entities = entities, step = "MAIN_CLEANUP", turn = turn,
        auraContributions = lastRecruit.auraContributions.filterNot { it.target == formerHero.ref })
    return openTavernCombat(friendly, ghost, rules, options)
}
