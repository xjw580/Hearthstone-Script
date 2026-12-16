package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 随机施法、黑暗之赐、铸币成长和特殊刷新的酒馆法术规则
 * @author 肖嘉威
 * @date 2026/12/2 18:12
 */
internal object TavernSpecialSpellGrammar {
    private val markup = Regex("""</?[bi]>|\s+""")
    private val target = EntitySelector.Chosen("target")
    private val minionTarget = listOf(TargetSpec("target", EntitySelector.Minions()))
    private val counter = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")

    private val giftStats = Regex("""^\+(\d+)(?:/\+(\d+)|(攻击力|生命值))。""")
    private val placeholder = Regex("""\{(\d+)\}""")

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.type == "SPELL" && "4855" in card.printedTavernAbilities) return darkGift(card, catalogue)
        if (card.type != "BATTLEGROUND_SPELL") return null
        val text = card.text?.replace(markup, "") ?: return null
        val tags = card.scriptStats.mapValues { it.value.toString() }
        var targets = emptyList<TargetSpec>()
        var growth: ParsedAbility? = null
        val effects = when (text) {
            "选择一个随从。随机施放{0}个酒馆法术（尽可能以其为目标）。" -> {
                targets = minionTarget
                val count = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
                listOf(
                    Effect.Repeat(
                        IntValue.Constant(count),
                        EffectProgram(listOf(Effect.CastRandomTavernSpell(target)))
                    )
                )
            }

            "获得{0}枚铸币。（每回合都会提升！）" -> {
                growth = ParsedAbility(
                    "triggered", AbilityDefinition(
                        "grow-gold",
                        AbilityKindEnum.TRIGGER,
                        program = EffectProgram(listOf(Effect.ImproveTavernCounter)),
                        trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn(true)),
                        activeZones = setOf("HAND")
                    )
                )
                listOf(Effect.GainGold(counter))
            }

            "发现一张具有黑暗之赐的你多数随从的类型的随从牌。" ->
                listOf(TavernMinionDiscoveryEnum.DARK_GIFT_MAJORITY_ANY_TIER)

            "发现两张具有黑暗之赐的等级6的随从牌。" -> List(2) { TavernMinionDiscoveryEnum.DARK_GIFT_TIER_SIX }
            "选择个随从，获取一张该随从的原始版复制。然后选择并使其获得一项黑暗之赐。" -> {
                targets = minionTarget
                listOf(TavernMinionDiscoveryEnum.DARK_GIFT_PLAIN_COPY)
            }

            "在本回合中，你的刷新有时为有用的刷新。" -> listOf(
                Effect.Enchant(
                    EntitySelector.Controller,
                    EnchantmentDefinition("tavern-helpful-refresh", duration = EffectDurationEnum.END_OF_TURN)
                )
            )

            "使一个随从获得每种额外关键词。" -> {
                targets = minionTarget
                listOf(
                    Effect.Enchant(
                        target, EnchantmentDefinition(
                            "tavern-all-bonus-keywords", mapOf(
                                "TAUNT" to 1,
                                "DIVINE_SHIELD" to 1,
                                "REBORN" to 1,
                                "KEYWORD_RESILIENT" to 1,
                                "WINDFURY" to 1,
                                "VENOMOUS" to 1
                            )
                        )
                    )
                )
            }

            else -> return null
        }
        val play =
            ParsedAbility("onPlay", AbilityDefinition("play", AbilityKindEnum.PLAY, targets, EffectProgram(effects)))
        return ParsedCard(tags, listOfNotNull(play, growth), emptyList(), syntaxParsed = true)
    }

    private fun darkGift(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        val text = card.text?.trim() ?: return null
        val resolved = placeholder.replace(text) { match ->
            val stat = "TAG_SCRIPT_DATA_NUM_${1 + match.groupValues[1].toInt()}"
            card.scriptStats[stat]?.toString() ?: match.value
        }
        if (placeholder.containsMatchIn(resolved)) return null
        val stats = giftStats.find(resolved)
        val value = stats?.groupValues?.get(1)?.toInt()
        val healthOnly = stats?.groupValues?.get(3) == "生命值"
        val attack = if (healthOnly) 0 else value ?: 0
        val health = stats?.groupValues?.get(2)?.toIntOrNull() ?: if (healthOnly) value ?: 0 else 0
        val description = resolved.removePrefix(stats?.value.orEmpty()).trim()
        val attached = CardTextParser.parse(card.copy(type = "MINION", text = description), catalogue)
        if (attached.reasons.isNotEmpty() || attached.abilities.any { it.definition.kind == AbilityKindEnum.PLAY }) return null
        return attached.copy(
            tags = attached.tags + mapOf(
                "IS_NIGHTMARE_BONUS" to "1", "ATK" to attack.toString(),
                "HEALTH" to health.toString()
            )
        )
    }
}
