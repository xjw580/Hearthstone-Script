package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.SideEnum

/**
 * 按当前对局状态计算手牌自身的费用修正
 * @author 肖嘉威
 * @date 2026/12/2 02:44
 */
internal fun scaledHandCostAura(metric: String, adjustment: () -> Int): AuraSyntax? {
    val hand = EntitySelector.InZone("HAND", SideEnum.FRIENDLY)
    val hero = EntitySelector.Hero(SideEnum.FRIENDLY)
    var condition: RuleCondition = RuleCondition.Always
    val factor = when (val subject = metric.replace("在本回合中，", "在本回合中")) {
        "你每有1张其他手牌" -> IntValue.Count(EntitySelector.Except(hand, EntitySelector.Self))
        "你每有1张手牌" -> IntValue.Count(hand)
        "你的对手每有1张手牌" -> IntValue.Count(EntitySelector.InZone("HAND", SideEnum.ENEMY))
        "你手牌中每有1张法术牌" -> IntValue.Count(EntitySelector.Filtered(hand, RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", "SPELL")))
        "你每有1点护甲值" -> IntValue.Tag(hero, "ARMOR")
        "你的英雄每缺失1点生命值" -> IntValue.Tag(hero, "DAMAGE")
        "你的英雄每有1点攻击力" -> IntValue.Tag(hero, "ATK")
        "你的武器每有1点攻击力" -> {
            val weapon = TargetSyntax(TargetTypeEnum.WEAPON, TextSideEnum.FRIENDLY)
            condition = presenceCondition(weapon)
            IntValue.Tag(selector(weapon), "ATK")
        }
        "在本回合中你每使用过1张牌" -> IntValue.Tag(EntitySelector.Controller, "NUM_CARDS_PLAYED_THIS_TURN")
        "在本回合中你每抽过1张牌", "在本回合中你每抽1张牌", "在本回合中每抽1张牌" ->
            IntValue.Tag(EntitySelector.Controller, "NUM_CARDS_DRAWN_THIS_TURN")
        "你每控制1个奥秘" -> IntValue.Count(selector(TargetSyntax(TargetTypeEnum.SECRET, TextSideEnum.FRIENDLY)))
        "战场上每有1个其他随从", "战场上每有1个随从" -> IntValue.Count(EntitySelector.Minions(SideEnum.ANY))
        "每有1个敌方随从", "你的对手每控制1个随从" -> IntValue.Count(EntitySelector.Minions(SideEnum.ENEMY))
        "你每控制1个随从", "每有1个友方随从" -> IntValue.Count(EntitySelector.Minions(SideEnum.FRIENDLY))
        "每有1个受伤的随从" -> IntValue.Count(selector(TargetSyntax(TargetTypeEnum.MINION, damaged = true)))
        "每有1个受伤的友方角色" -> IntValue.Count(selector(TargetSyntax(TargetTypeEnum.CHARACTER, TextSideEnum.FRIENDLY, damaged = true)))
        "每有1个被冻结的敌人" -> IntValue.Count(selector(TargetSyntax(TargetTypeEnum.CHARACTER, TextSideEnum.ENEMY, frozen = true)))
        else -> {
            val prefix = when {
                subject.startsWith("你每控制1个") -> "你每控制1个"
                subject.startsWith("每有1个友方") -> "每有1个友方"
                subject.startsWith("战场上每有1个其他") -> "战场上每有1个其他"
                else -> return null
            }
            val race = minionRaces[subject.removePrefix(prefix)] ?: return null
            val side = if (prefix == "战场上每有1个其他") TextSideEnum.ANY else TextSideEnum.FRIENDLY
            IntValue.Count(selector(TargetSyntax(TargetTypeEnum.MINION, side, race = race)))
        }
    }
    return AuraSyntax(TargetSyntax(TargetTypeEnum.SELF, zones = setOf("HAND")), mapOf("COST" to adjustment()),
        condition, activeZone = "HAND", multiplier = factor)
}
