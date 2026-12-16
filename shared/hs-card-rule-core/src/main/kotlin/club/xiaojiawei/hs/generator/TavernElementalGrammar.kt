package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 元素祈咒与酒馆元素成长规则
 * @author 肖嘉威
 * @date 2026/12/2 17:59
 */
internal object TavernElementalGrammar {
    val invocations = listOf("BG37_890", "BG37_891", "BG37_892", "BG37_893")
    private val markup = Regex("</?[bi]>|\\s+")
    private val deathrattle = Regex("""亡语：使你的元素获得\+\{0\}/\+\{1\}(，触发两次)?。（在本局对战中，你每使用过一张元素牌都会提升！）""")
    private val eruption = Regex("每当你使用一张元素牌，随机对其施放(一|2)个元素祈咒。")
    private val avalanche = Regex("""发动（\{0\}）：出售一个友方元素以获得其额外关键词和(双倍)?属性值。""")
    private val slab = Regex("""发动（(?:\{2\}|0)）：使你在本回合中购买的下一个随从获得\+\{0\}/\+\{1\}并使其属性值(翻倍|变为三倍)。""")
    private val barrens = Regex("""酒馆总会额外提供\{0\}张酒馆法术牌。你的酒馆法术使随从额外获得\+(\d+)/\+(\d+)。""")
    private val elementals = EntitySelector.Filtered(EntitySelector.Minions(SideEnum.FRIENDLY),
        RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.ELEMENTAL))

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453" || card.type != "MINION" || CardRaceEnum.ELEMENTAL !in card.races.orEmpty()) return null
        val body = card.text?.replace(markup, "") ?: return null
        val dependencies = mutableSetOf<String>()
        barrens.matchEntire(body)?.let { match ->
            val slots = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
            val modifiers = mapOf("TAVERN_ADDITIONAL_SPELL_SLOTS" to slots,
                "TAVERN_AURA_SPELL_ATTACK" to match.groupValues[1].toInt(),
                "TAVERN_AURA_SPELL_HEALTH" to match.groupValues[2].toInt())
            val aura = AuraDefinition(EntitySelector.Controller, EnchantmentDefinition("barrens-elemental", modifiers))
            val base = CardTextParser.parse(card.copy(text = ""), catalogue)
            return base.copy(tags = base.tags + ("AURA" to "1"),
                auras = listOf(AbilityDefinition("barrens-elemental", AbilityKindEnum.AURA, aura = aura)))
        }
        val ability = deathrattle.matchEntire(body)?.let { match ->
            val attack = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
            val health = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"] ?: return null
            val scale = IntValue.Add(IntValue.Constant(1), IntValue.Tag(EntitySelector.Controller, "2878"))
            val buff = Effect.ModifyStats(elementals, IntValue.Multiply(scale, IntValue.Constant(attack)),
                IntValue.Multiply(scale, IntValue.Constant(health)))
            val times = if (match.groupValues[1].isEmpty()) 1 else 2
            ParsedAbility("deathrattle", AbilityDefinition("deathrattle", AbilityKindEnum.DEATHRATTLE,
                program = EffectProgram(List(times) { buff })))
        } ?: eruption.matchEntire(body)?.let { match ->
            val count = if (match.groupValues[1] == "一") 1 else 2
            val played = EntitySelector.EventSource
            val condition = RuleCondition.All(listOf(
                RuleCondition.InFriendlyRecruit, RuleCondition.Not(RuleCondition.SourceIsEventSource),
                RuleCondition.HasTag(played, "CARDTYPE", "MINION"), RuleCondition.HasRace(played, CardRaceEnum.ELEMENTAL),
            ))
            dependencies += invocations
            val cast = Effect.RandomChoice(invocations.map {
                WeightedProgram(1.0, EffectProgram(listOf(Effect.CastTavernSpell(it, played))))
            })
            ParsedAbility("triggered", AbilityDefinition("invoke-played-elemental", AbilityKindEnum.TRIGGER,
                program = EffectProgram(List(count) { cast }), trigger = TriggerSpec(EventKindEnum.CARD_PLAYED, condition)))
        } ?: slab.matchEntire(body)?.let { match ->
            val multiplier = if (match.groupValues[1] == "翻倍") 2 else 3
            val attack = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")
            val health = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2")
            ParsedAbility("activated", AbilityDefinition("prepare-purchase", AbilityKindEnum.ACTIVATED,
                program = EffectProgram(listOf(Effect.BuffNextPurchasedMinion(attack, health, multiplier)))))
        } ?: avalanche.matchEntire(body)?.let { match ->
            val multiplier = if (match.groupValues[1].isEmpty()) 1 else 2
            val target = TargetSpec("elemental", EntitySelector.Except(elementals, EntitySelector.Self))
            ParsedAbility("activated", AbilityDefinition("sell-elemental", AbilityKindEnum.ACTIVATED, targets = listOf(target),
                program = EffectProgram(listOf(Effect.SellForStatsAndKeywords(EntitySelector.Chosen(target.key), multiplier)))))
        } ?: return null
        val base = CardTextParser.parse(card.copy(text = ""), catalogue)
        val extra = when (ability.definition.kind) {
            AbilityKindEnum.DEATHRATTLE -> mapOf("DEATHRATTLE" to "1")
            AbilityKindEnum.TRIGGER -> mapOf("TRIGGER_VISUAL" to "1")
            else -> emptyMap()
        }
        return base.copy(tags = base.tags + card.scriptStats.mapValues { it.value.toString() } + extra,
            abilities = listOf(ability), dependencies = dependencies)
    }
}
