package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.RuleSet
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimEntityRef
import club.xiaojiawei.hs.sdk.cards.SimulationIssue
import club.xiaojiawei.hs.sdk.cards.SimulationState

/**
 * 已知实体的卡牌规则支持边界
 * @author 肖嘉威
 * @date 2026/11/7 03:14
 */
internal fun unsupportedCardIssue(cardId: String?, ref: SimEntityRef, rules: RuleSet): SimulationIssue? {
    val definition = rules.find(cardId) ?: return null
    if (definition.unsupportedFeatures.isEmpty()) return null
    // 规则没有声明不支持部分的生效区域，不能按区域或沉默状态豁免。
    return SimulationIssue("CARD_RULE_UNSUPPORTED",
        "实体 $ref 的卡牌 $cardId 含有未支持规则：${definition.unsupportedFeatures.joinToString("；")}", cardId)
}

internal class UnsupportedCardRule(val issue: SimulationIssue) : RuntimeException(issue.message)

internal const val ECHO_ENCHANTMENT = "GIL_000"

private val ordinaryPlayKinds = setOf(AbilityKindEnum.PLAY, AbilityKindEnum.BATTLECRY)
private val comboPlayKinds = ordinaryPlayKinds + AbilityKindEnum.COMBO
private val nonComboPlayKinds = ordinaryPlayKinds + AbilityKindEnum.WITHOUT_COMBO

internal fun SimulationState.boardSize(playerId: Int) = entities.values.count {
    it.controllerId == playerId && it.zone == "PLAY" && it.tags["CARDTYPE"] in setOf("MINION", "LOCATION")
}

internal fun SimEntity.availableMana(): Long {
    fun amount(tag: String) = number(tag)?.toLong()
        ?: throw RequiredInformation(ResolutionQuery.attributeKey(ref, tag), "计算可用法力值需要 $tag")
    return (amount("RESOURCES") + amount("TEMP_RESOURCES") - amount("RESOURCES_USED")).coerceAtLeast(0)
}

internal fun playAbilityKinds(entity: SimEntity, player: SimEntity?, entities: Collection<SimEntity>,
                              automaticCast: Boolean = false): Set<AbilityKindEnum> {
    var kinds = comboAbilityKinds(entity, player)
    if (!automaticCast && entity.abilities.any { it.enabled && it.definition.kind == AbilityKindEnum.OUTCAST } && atHandEdge(entity, entities))
        kinds = kinds + AbilityKindEnum.OUTCAST
    if (entity.abilities.any { it.enabled && it.definition.kind == AbilityKindEnum.FINALE }) {
        val owner = player ?: throw RequiredInformation("player:${entity.controllerId}", "压轴判定需要玩家实体")
        val available = owner.availableMana()
        val cost = if (automaticCast) 0 else entity.number("COST") ?: throw RequiredInformation(ResolutionQuery.attributeKey(entity.ref, "COST"), "压轴判定需要卡牌费用")
        if (available == cost.toLong()) kinds = kinds + AbilityKindEnum.FINALE
    }
    return kinds
}

private fun atHandEdge(entity: SimEntity, entities: Collection<SimEntity>): Boolean {
    val hand = entities.filter { it.zone == "HAND" && it.controllerId == entity.controllerId }
    if (hand.size <= 2) return true
    val occupied = hand.mapNotNull { it.position?.takeIf { pos -> pos > 0 } }
    if (occupied.distinct().size != occupied.size) throw UnsupportedMechanic("流放判定遇到重复的手牌位置")
    if (occupied.size == hand.size) return entity.position == occupied.min() || entity.position == occupied.max()
    val slots = 1..hand.size
    if (occupied.all { it in slots }) {
        val possible = entity.position?.takeIf { it in slots }?.let(::listOf) ?: (slots - occupied.toSet())
        val edges = possible.count { it == 1 || it == hand.size }
        if (edges == 0 || edges == possible.size) return edges > 0
    }
    val missing = if ((entity.position ?: 0) <= 0) entity else hand.first { (it.position ?: 0) <= 0 }
    throw RequiredInformation(ResolutionQuery.attributeKey(missing.ref, "ZONE_POSITION"), "流放判定需要己方手牌位置")
}

private fun comboAbilityKinds(entity: SimEntity, player: SimEntity?): Set<AbilityKindEnum> {
    if (entity.abilities.none { it.enabled && (it.definition.kind == AbilityKindEnum.COMBO || it.definition.kind == AbilityKindEnum.WITHOUT_COMBO) }) return ordinaryPlayKinds
    if (player == null) throw RequiredInformation("player:${entity.controllerId}", "连击判定需要出牌玩家实体")
    val active = player.number("COMBO_ACTIVE")?.let { it > 0 }
        ?: player.number("NUM_CARDS_PLAYED_THIS_TURN")?.let { it > 0 }
        ?: throw RequiredInformation(
            ResolutionQuery.attributeKey(player.ref, "COMBO_ACTIVE"),
            "需要玩家出牌前的连击状态"
        )
    return if (active) comboPlayKinds else nonComboPlayKinds
}
