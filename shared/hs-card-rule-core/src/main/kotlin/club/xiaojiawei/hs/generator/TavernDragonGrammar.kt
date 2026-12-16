package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆龙族的多彩幼龙、回合结束成长和发动规则
 * @author 肖嘉威
 * @date 2026/12/2 18:13
 */
internal object TavernDragonGrammar {
    private const val storm = "BG37_311"
    private const val roar = "BG28_814"
    private val drakes = (634..638).map { "BG34_${it}t" }
    private val markup = Regex("""</?[bi]>|\[x]|\s+""")
    private val friendly = EntitySelector.Minions(SideEnum.FRIENDLY)
    private val dragons = EntitySelector.Filtered(friendly, RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.DRAGON))
    private val otherDragons = EntitySelector.Except(dragons, EntitySelector.Self)
    private val chosen = EntitySelector.Chosen("target")
    private val slot1 = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")
    private val slot2 = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2")

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453") return null
        val text = card.text?.replace(markup, "") ?: return null
        val golden = card.cardId.endsWith("_G") || card.cardId.endsWith("_Gt")
        val count = if (golden) 2 else 1
        val repeatClause = if (golden) "，触发两次" else ""
        val quantity = if (golden) "2张" else "一张"
        val dependencies = mutableSetOf<String>()
        val abilities = mutableListOf<ParsedAbility>()
        val tags = cardKeywordTags.values.associateWith { "0" }.toMutableMap()
        tags.putAll(card.printedMinionStates)
        tags.putAll(card.printedTavernAbilities.associateWith { "1" })
        tags.putAll(card.scriptStats.mapValues { it.value.toString() })
        fun ability(kind: AbilityKindEnum, effects: List<Effect>, targets: List<TargetSpec> = emptyList(), trigger: TriggerSpec? = null) {
            val name = when (kind) {
                AbilityKindEnum.PLAY -> "onPlay"
                AbilityKindEnum.ACTIVATED -> "activated"
                AbilityKindEnum.TRIGGER -> "triggered"
                AbilityKindEnum.BATTLECRY -> "battlecry"
                AbilityKindEnum.DEATHRATTLE -> "deathrattle"
                else -> error("龙族卡文不使用此能力：$kind")
            }
            abilities += ParsedAbility(name, AbilityDefinition("$name-${abilities.size + 1}", kind, targets, EffectProgram(effects), trigger))
        }
        fun repeated(effect: Effect): List<Effect> = List(count) { effect }
        fun battlecry(vararg effects: Effect) = ability(AbilityKindEnum.BATTLECRY, effects.toList())
        when (text) {
            "在你的回合结束时，使你的龙获得+{1}/+{1}并提升此效果。" ->
                ability(AbilityKindEnum.TRIGGER, listOf(Effect.ModifyStats(dragons, slot2, slot2), Effect.ImproveDragonStatReward),
                    trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn()))
            "在你的回合结束时，施放艾泽里特强化，触发${if (golden) "四" else "两"}次。" -> {
                dependencies += "BG28_169"
                ability(AbilityKindEnum.TRIGGER, List(count * 2) { Effect.CastTavernSpell("BG28_169") },
                    trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn()))
            }
            "使你的随从获得+{0}/+{1}，触发两次。" ->
                ability(AbilityKindEnum.PLAY, List(2) { Effect.ModifyStats(friendly, slot1, slot2) })
            "使你的龙获得“在你的回合结束时，获得+{0}/+{1}。”" ->
                ability(AbilityKindEnum.PLAY, listOf(Effect.GrantTurnEndStats(dragons, slot1, slot2)))
            "使一个友方随从获得“在你的回合结束时，获得+{0}/+{1}。”" ->
                ability(AbilityKindEnum.PLAY, listOf(Effect.GrantTurnEndStats(chosen, slot1, slot2)), listOf(TargetSpec(chosen.key, friendly)))
            "发动（{0}）：施放巨龙风暴$repeatClause。在你使用一张龙牌后，复原此效果。" -> {
                dependencies += storm
                ability(AbilityKindEnum.ACTIVATED, repeated(Effect.CastTavernSpell(storm)))
                val played = EntitySelector.EventSource
                val dragonPlayed = RuleCondition.All(listOf(RuleCondition.InFriendlyRecruit,
                    RuleCondition.HasTag(played, "CARDTYPE", "MINION"), RuleCondition.HasRace(played, CardRaceEnum.DRAGON)))
                ability(AbilityKindEnum.TRIGGER, listOf(Effect.RefreshMinionActivation), trigger = TriggerSpec(EventKindEnum.CARD_RESOLVED, dragonPlayed))
            }
            "发动（{0}）：对本随从和另一个友方随从施放回响咆哮$repeatClause。" -> {
                dependencies += roar
                val casts = listOf(Effect.CastTavernSpell(roar, EntitySelector.Self), Effect.CastTavernSpell(roar, chosen))
                ability(AbilityKindEnum.ACTIVATED, List(count) { casts }.flatten(),
                    listOf(TargetSpec(chosen.key, EntitySelector.Except(friendly, EntitySelector.Self))))
            }
            "发动（{1}）：触发所有友方回合结束效果$repeatClause。" ->
                ability(AbilityKindEnum.ACTIVATED, repeated(Effect.TriggerFriendlyTurnEnd))
            "发动（{0}）：发现${if (golden) "两张" else "一张"}来自大型时空扭曲的消耗为（2）的卡牌。" ->
                ability(AbilityKindEnum.ACTIVATED, repeated(TavernMinionDiscoveryEnum.MAJOR_TIMEWARP_TWO_CHRONUM))
            "亡语，进击：获取${quantity}回响咆哮。", "战吼，亡语，进击：随机获取${quantity}巨龙风暴。" -> {
                val withBattlecry = text.startsWith("战吼")
                val reward = if (withBattlecry) storm else roar
                dependencies += reward
                val gain = listOf(Effect.AddToHand(reward, count))
                if (withBattlecry) ability(AbilityKindEnum.BATTLECRY, gain)
                ability(AbilityKindEnum.DEATHRATTLE, gain)
                ability(AbilityKindEnum.TRIGGER, gain, trigger = TriggerSpec(EventKindEnum.ATTACK_DECLARED, RuleCondition.Rally))
                tags["BACON_RALLY"] = "1"
            }
            "在你的回合结束时，随机获取${quantity}多彩幼龙。", "在你的回合结束时，随机获取${quantity}多彩幼龙并触发其战吼。" -> {
                dependencies += drakes
                val trigger = text.endsWith("并触发其战吼。")
                val gain = Effect.RandomChoice(drakes.map { WeightedProgram(1.0, EffectProgram(listOf(Effect.AddToHand(it, triggerBattlecry = trigger)))) })
                ability(AbilityKindEnum.TRIGGER, repeated(gain), trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn()))
            }
            "战吼：随机获取${if (golden) "两张" else "一张"}消耗{0}枚铸币的酒馆法术牌。" -> {
                val cost = card.scriptStats[slot1.name] ?: return null
                ability(AbilityKindEnum.BATTLECRY, repeated(Effect.GainRandomTavernCard(CardTypeEnum.BATTLEGROUND_SPELL, printedCost = cost)))
            }
            "战吼：在本局对战中，你的酒馆法术使随从额外获得+{0}生命值。" ->
                battlecry(Effect.IncreaseTavernSpellStats(IntValue.Constant(0), slot1))
            "战吼：在本局对战中，你的酒馆法术使随从额外获得+{0}攻击力。" ->
                battlecry(Effect.IncreaseTavernSpellStats(slot1, IntValue.Constant(0)))
            "战吼：使你的其他龙获得+{0}/+{1}。" -> battlecry(Effect.ModifyStats(otherDragons, slot1, slot2))
            else -> return null
        }
        if (abilities.any { it.kind == "battlecry" }) tags["BATTLECRY"] = "1"
        if (abilities.any { it.kind == "deathrattle" }) tags["DEATHRATTLE"] = "1"
        if (abilities.any { it.kind == "triggered" }) tags["TRIGGER_VISUAL"] = "1"
        val missing = dependencies.filter { catalogue.cardById(it) == null }
        if (missing.isNotEmpty()) {
            val reason = "龙族效果缺少关联卡牌：${missing.joinToString()}"
            return ParsedCard(tags, emptyList(), listOf(reason), failureStage = "lowering", catalogueIssues = listOf(reason))
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
