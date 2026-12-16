package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.AbilityDefinition
import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EffectProgram
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.EventKindEnum
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.SideEnum
import club.xiaojiawei.hs.sdk.cards.TargetSpec
import club.xiaojiawei.hs.sdk.cards.TavernMinionDiscoveryEnum
import club.xiaojiawei.hs.sdk.cards.TriggerSpec

/**
 * 时空扭曲随从的发现规则
 * @author 肖嘉威
 * @date 2026/12/2 18:00
 */
internal object TimewarpedDiscoverGrammar {
    private val markup = Regex("""</?[bi]>|\s+""")

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.type != "MINION" || card.cardSet != "1453") return null
        val golden = card.tavernPremium == 1
        val count = if (golden) "两张" else "一张"
        val text = card.text?.replace(markup, "") ?: return null
        val activate = "发动（{0}）："
        if (text == "亡语：获取击杀本随从的敌方随从的${if (golden) "2张" else "一张"}复制。复制具有所有生命值和附加效果。") {
            val ability = AbilityDefinition("copy-killer", AbilityKindEnum.DEATHRATTLE,
                program = EffectProgram(List(if (golden) 2 else 1) { Effect.CopyTavernKiller }))
            val base = CardTextParser.parse(card.copy(text = ""), catalogue)
            return base.copy(tags = base.tags + ("DEATHRATTLE" to "1"), abilities = listOf(ParsedAbility("deathrattle", ability)))
        }
        if (text == "${activate}发现${if (golden) "两个" else "一个"}等级{1}的暗月奖品。") {
            val tier = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"] ?: return null
            val prizes = catalogue.darkmoonPrizes(tier)
            if (prizes.isEmpty()) return ParsedCard(emptyMap(), emptyList(), listOf("卡库缺少等级 $tier 的暗月奖品"))
            catalogue.cardsById(prizes)
            val effect = Effect.DiscoverCard("SPELL", fixedPool = prizes)
            val ability = AbilityDefinition(
                "activate-discover", AbilityKindEnum.ACTIVATED,
                program = EffectProgram(List(if (golden) 2 else 1) { effect })
            )
            return ParsedCard(
                card.scriptStats.mapValues { it.value.toString() }, listOf(ParsedAbility("activated", ability)),
                emptyList(), dependencies = prizes, syntaxParsed = true
            )
        }
        val discovery = when (text) {
            "${activate}选择另一个友方随从，发现${if (golden) "2张" else "一张"}相同类型的随从牌。" ->
                TavernMinionDiscoveryEnum.SAME_TYPE

            "${activate}发现${count}来自小型时空扭曲的消耗为（2）的随从牌。" ->
                TavernMinionDiscoveryEnum.MINOR_TIMEWARP_TWO_CHRONUM

            "${activate}发现${count}等级{1}或以上的具有黑暗之赐的你多数随从的类型的随从牌。" ->
                TavernMinionDiscoveryEnum.DARK_GIFT_MAJORITY_TYPE

            "当你出售本随从时，发现${count}具有黑暗之赐的等级{0}的随从牌。（每回合都会提升！）" ->
                TavernMinionDiscoveryEnum.DARK_GIFT_AT_TIER

            else -> return null
        }
        val base = CardTextParser.parse(card.copy(text = ""), catalogue)
        if (base.reasons.isNotEmpty()) return base
        val program = EffectProgram(List(if (golden) 2 else 1) { discovery })
        val tags = base.tags + card.scriptStats.mapValues { it.value.toString() }
        if (discovery == TavernMinionDiscoveryEnum.DARK_GIFT_AT_TIER) {
            val sold = AbilityDefinition(
                "sold-discover", AbilityKindEnum.TRIGGER, program = program,
                trigger = TriggerSpec(EventKindEnum.MINION_SOLD, RuleCondition.SourceIsEventTarget)
            )
            val upgrade = AbilityDefinition(
                "grow-tier", AbilityKindEnum.TRIGGER,
                program = EffectProgram(listOf(Effect.UpgradeSpellcraftTier)),
                trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn(true))
            )
            return base.copy(
                tags = tags,
                abilities = listOf(ParsedAbility("triggered", sold), ParsedAbility("triggered", upgrade))
            )
        }
        val targets = if (discovery == TavernMinionDiscoveryEnum.SAME_TYPE) {
            listOf(
                TargetSpec(
                    "target",
                    EntitySelector.Except(EntitySelector.Minions(SideEnum.FRIENDLY), EntitySelector.Self)
                )
            )
        } else emptyList()
        val ability = AbilityDefinition("activate-discover", AbilityKindEnum.ACTIVATED, targets, program)
        return base.copy(
            tags = tags,
            abilities = listOf(ParsedAbility("activated", ability))
        )
    }
}
