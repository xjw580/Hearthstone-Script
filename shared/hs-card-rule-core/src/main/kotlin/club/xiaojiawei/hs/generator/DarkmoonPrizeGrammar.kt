package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆暗月奖品的施放效果
 * @author 肖嘉威
 * @date 2026/12/2 18:24
 */
internal object DarkmoonPrizeGrammar {
    private val markup = Regex("""</?[bi]>|\s+""")

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.type != "SPELL" || card.cardSet != "1453") return null
        val text = card.text?.replace(markup, "") ?: return null
        val tags = card.scriptStats.mapValues { it.value.toString() }
        var targets = emptyList<TargetSpec>()
        var dependencies = emptySet<String>()
        val effects = when (text) {
            "发现一个新的英雄技能。" -> listOf(Effect.DiscoverTavernHeroPower)
            "用香蕉果盘填满你的手牌。" -> {
                val bananas =
                    catalogue.cardById("BG28_897")?.takeIf { it.name == "香蕉果盘" && it.type == "BATTLEGROUND_SPELL" }
                        ?: return ParsedCard(tags, emptyList(), listOf("卡库缺少香蕉果盘"))
                dependencies = setOf(bananas.cardId)
                val hand = IntValue.Count(EntitySelector.InZone("HAND", SideEnum.FRIENDLY))
                val room = IntValue.Add(
                    IntValue.Tag(EntitySelector.Controller, "MAXHANDSIZE"),
                    IntValue.Multiply(hand, IntValue.Constant(-1))
                )
                listOf(Effect.Repeat(room, EffectProgram(listOf(Effect.AddToHand(bananas.cardId)))))
            }

            "发现一个高一级的随从（最高等级7）。" -> {
                val tier = IntValue.CurrentTavernTier
                val next = Effect.DiscoverTavernMinion(IntValue.Add(tier, IntValue.Constant(1)))
                val capped = Effect.DiscoverTavernMinion(IntValue.Constant(7))
                listOf(
                    Effect.Conditional(
                        RuleCondition.LessThan(tier, IntValue.Constant(7)),
                        EffectProgram(listOf(next)),
                        EffectProgram(listOf(capped))
                    )
                )
            }

            "将一个非金色友方随从移回你的手牌，并使其获得+{0}/+{1}。" -> {
                val candidates = EntitySelector.Filtered(
                    EntitySelector.Minions(SideEnum.FRIENDLY),
                    RuleCondition.HasTag(EntitySelector.Self, "PREMIUM", "0")
                )
                targets = listOf(TargetSpec("target", candidates))
                val attack = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
                val health = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"] ?: return null
                listOf(
                    Effect.ReturnToHand(
                        EntitySelector.Chosen("target"),
                        EnchantmentDefinition("BGS_Treasures_034e", mapOf("ATK" to attack, "HEALTH" to health))
                    )
                )
            }

            "随机使酒馆中的一个随从变为金色。" -> listOf(Effect.MakeRandomTavernMinionGolden)
            "偷取酒馆中的所有卡牌，然后刷新酒馆。" -> listOf(Effect.StealTavernStock, Effect.RefreshTavern(0, 0))
            "在本回合中，酒馆法术消耗的铸币减少（{0}）枚。" -> {
                val amount = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")
                if (amount.name !in card.scriptStats) return null
                listOf(Effect.DiscountTavernSpellsThisTurn(amount))
            }

            else -> return null
        }
        val ability = AbilityDefinition("prize", AbilityKindEnum.PLAY, targets, EffectProgram(effects))
        return ParsedCard(
            tags,
            listOf(ParsedAbility("onPlay", ability)),
            emptyList(),
            dependencies = dependencies,
            syntaxParsed = true
        )
    }
}
