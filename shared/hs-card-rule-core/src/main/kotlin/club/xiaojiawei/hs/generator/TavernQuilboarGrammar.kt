package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 将酒馆野猪人的鲜血宝石和额外关键词卡文转换为能力。
 * @author 肖嘉威
 * @date 2026/12/2 18:00
 */
internal object TavernQuilboarGrammar {
    private val markup = Regex("""</?[bi]>|\[x]|\s+""")
    private val friendly = EntitySelector.Minions(SideEnum.FRIENDLY)
    private val quilboars = EntitySelector.Filtered(friendly, RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.QUILBOAR))
    private val keywordGems = listOf("BG20_GEM_Taunt", "BG20_GEM_DivineShield", "BG20_GEM_Reborn")
    private const val remaining = "TAG_SCRIPT_DATA_NUM_1"
    private const val perTurn = "TAG_SCRIPT_DATA_NUM_2"
    private const val interval = "TAG_SCRIPT_DATA_NUM_3"

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.type != "MINION" || card.cardSet != "1453" || CardRaceEnum.QUILBOAR !in card.races.orEmpty()) return null
        val text = card.text?.replace(markup, "") ?: return null
        val golden = card.tavernPremium == 1
        val copies = if (golden) 2 else 1
        val gems = if (golden) "两张" else "一张"
        val number = if (golden) "2张" else "一张"
        val keywords = if (golden) "两个" else "一个"
        val tags = mutableMapOf<String, String>()
        val dependencies = mutableSetOf<String>()
        val abilities = when (text) {
            "每当一个友方进击随从攻击，本随从对你的所有随从各使用{0}张鲜血宝石。" -> {
                val count = card.scriptStats[remaining] ?: return null
                val attacker = EntitySelector.EventSource
                val friendlyRally = RuleCondition.All(listOf(owned(attacker), RuleCondition.HasTag(attacker, "BACON_RALLY", "1")))
                listOf(trigger(EventKindEnum.ATTACK_DECLARED, friendlyRally, Effect.PlayBloodGems(friendly, IntValue.Constant(count))))
            }
            "发动（{1}）：获取{0}张视为酒馆法术的鲜血宝石。" -> {
                val count = card.scriptStats[remaining] ?: return null
                dependencies += "BG20_GEM"
                listOf(ability(AbilityKindEnum.ACTIVATED, Effect.GainTavernSpellGems(count)))
            }
            "发动（{1}）：弃一张牌以使本随从对你的所有随从各使用{0}张鲜血宝石。" -> {
                val count = card.scriptStats[remaining] ?: return null
                val hand = EntitySelector.InZone("HAND", SideEnum.FRIENDLY)
                val cost = Effect.Discard(EntitySelector.Chosen("target"))
                val benefit = Effect.PlayBloodGems(friendly, IntValue.Constant(count))
                listOf(ParsedAbility("activated", AbilityDefinition("activated", AbilityKindEnum.ACTIVATED,
                    listOf(TargetSpec("target", hand)), program(cost, benefit))))
            }
            "每当一个友方随从获得一个额外关键词，本随从对你的所有随从各使用{0}张鲜血宝石。" -> {
                val amount = card.scriptStats[remaining] ?: return null
                listOf(trigger(EventKindEnum.BONUS_KEYWORD_GAINED, owned(EntitySelector.EventTarget),
                    Effect.Repeat(IntValue.EventAmount, program(Effect.PlayBloodGems(friendly, IntValue.Constant(amount))))))
            }
            "战吼：本随从对一个友方野猪人使用{0}张鲜血宝石。（你的战队中每有一个不同的额外关键词都会提升！）" -> {
                val base = card.scriptStats[remaining] ?: return null
                val count = IntValue.Add(IntValue.Constant(base), IntValue.Multiply(IntValue.Constant(copies), IntValue.WarbandBonusKeywordCount))
                val target = TargetSpec("target", quilboars, optionalWhenNoCandidates = true)
                listOf(ability(AbilityKindEnum.BATTLECRY, Effect.PlayBloodGems(EntitySelector.Chosen("target"), count), listOf(target)))
            }
            "在你花掉{2}枚铸币后，直到下回合，随机获得${keywords}额外关键词。（还剩{0}枚！）",
            "每当你花掉{2}枚铸币，本随从对你的所有野猪人各使用${gems}鲜血宝石。（还剩{0}枚！）" -> {
                val cost = card.scriptStats[interval]?.takeIf { it > 0 } ?: return null
                if (remaining !in card.scriptStats) return null
                val reward = if (text.startsWith("在你花掉")) Effect.GainTavernBonusKeywords(copies)
                else Effect.PlayBloodGems(quilboars, IntValue.Constant(copies))
                listOf(trigger(EventKindEnum.TAVERN_GOLD_SPENT, owned(EntitySelector.EventSource, "PLAYER_ID"),
                    Effect.TavernGoldMilestone(cost, program(reward))))
            }
            "在你对随从使用鲜血宝石后，直到下回合，使其获得坚韧。（每回合限{1}次。）@" +
                "在你对随从使用鲜血宝石后，直到下回合，使其获得坚韧。（还剩{0}次！）" -> {
                val limit = card.scriptStats[perTurn] ?: return null
                val charges = IntValue.Tag(EntitySelector.Self, remaining)
                val playedGem = RuleCondition.Not(RuleCondition.All((keywordGems + "BG20_GEM").map {
                    RuleCondition.Not(RuleCondition.CardIs(EntitySelector.EventSource, it))
                }))
                val eligible = RuleCondition.All(listOf(owned(EntitySelector.EventSource),
                    playedGem, RuleCondition.GreaterThan(charges, IntValue.Constant(0))))
                val resilient = EnchantmentDefinition("BG37_Giant_811", mapOf("KEYWORD_RESILIENT" to 1),
                    duration = EffectDurationEnum.UNTIL_NEXT_RECRUIT)
                listOf(
                    trigger(EventKindEnum.BLOOD_GEM_PLAYED, eligible,
                        Effect.SetTavernCounter(IntValue.Add(charges, IntValue.Constant(-1))),
                        Effect.Enchant(EntitySelector.EventTarget, resilient)),
                    trigger(EventKindEnum.TURN_STARTED, RuleCondition.ControllerTurn(), Effect.SetTavernCounter(IntValue.Constant(limit)))
                )
            }
            "战吼，发动（{1}）：本随从对你的所有其他随从各使用{0}张鲜血宝石。" -> {
                val amount = card.scriptStats[remaining] ?: return null
                val effect = Effect.PlayBloodGems(EntitySelector.Except(friendly, EntitySelector.Self), IntValue.Constant(amount))
                listOf(ability(AbilityKindEnum.BATTLECRY, effect), ability(AbilityKindEnum.ACTIVATED, effect))
            }
            "嘲讽。在你使用一张野猪人后，获取${number}鲜血宝石，并对本随从使用${number}。" -> {
                dependencies += "BG20_GEM"
                tags["TAUNT"] = "1"
                val played = EntitySelector.EventSource
                val eligible = RuleCondition.All(listOf(owned(played), RuleCondition.HasTag(played, "CARDTYPE", "MINION"),
                    RuleCondition.HasRace(played, CardRaceEnum.QUILBOAR),
                    RuleCondition.Not(RuleCondition.SourceIsEventSource)))
                listOf(trigger(EventKindEnum.CARD_RESOLVED, eligible, Effect.AddToHand("BG20_GEM", copies),
                    Effect.PlayBloodGems(EntitySelector.Self, IntValue.Constant(copies))))
            }
            "战吼，亡语：获取${number}能使野猪人获得嘲讽，圣盾或复生的鲜血宝石。" -> {
                dependencies += keywordGems
                val reward = Effect.RandomChoice(keywordGems.map { WeightedProgram(1.0, program(Effect.AddToHand(it))) })
                val effect = Effect.Repeat(IntValue.Constant(copies), program(reward))
                listOf(ability(AbilityKindEnum.BATTLECRY, effect), ability(AbilityKindEnum.DEATHRATTLE, effect))
            }
            else -> return null
        }
        val base = CardTextParser.parse(card.copy(text = ""), catalogue)
        abilities.map { it.definition.kind }.filter { it == AbilityKindEnum.BATTLECRY || it == AbilityKindEnum.DEATHRATTLE }
            .forEach { tags[it.name] = "1" }
        return base.copy(tags = base.tags + card.scriptStats.mapValues { it.value.toString() } + tags,
            abilities = abilities, dependencies = dependencies, syntaxParsed = true)
    }

    private fun owned(entity: EntitySelector, tag: String = "CONTROLLER") =
        equalValues(IntValue.Tag(entity, tag), IntValue.Tag(EntitySelector.Self, "CONTROLLER"))

    private fun program(vararg effects: Effect) = EffectProgram(effects.toList())

    private fun ability(kind: AbilityKindEnum, effect: Effect, targets: List<TargetSpec> = emptyList()): ParsedAbility {
        val name = kind.name.lowercase()
        return ParsedAbility(name, AbilityDefinition(name, kind, targets, program(effect)))
    }

    private fun trigger(event: EventKindEnum, condition: RuleCondition, vararg effects: Effect) =
        ParsedAbility("triggered", AbilityDefinition(event.name.lowercase(), AbilityKindEnum.TRIGGER,
            program = program(*effects), trigger = TriggerSpec(event, condition)))
}
