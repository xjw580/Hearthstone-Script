package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 战吼随从购买折扣及其玩家附魔的卡文规则
 * @author 肖嘉威
 * @date 2026/12/2 18:07
 */
internal object TavernDragonDiscountGrammar {
    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453") return null
        val golden = card.cardId.endsWith("_G")
        val tags = card.scriptStats.mapValues { it.value.toString() }
        val amount = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")
        val discount = "BG37_009e"
        val aura = when (card.cardId.removeSuffix("_G")) {
            "BG37_009" -> {
                val purchases = if (golden) "下两张" else "下一张"
                if (card.text != "在你的回合结束时，使你购买的${purchases}<b>战吼</b>随从牌的消耗减少（{0}）枚。") return null
                if (amount.name !in tags || catalogue.cardById(discount) == null) {
                    val reason = "战吼购买折扣缺少印刷数值或玩家附魔"
                    return ParsedCard(tags, emptyList(), listOf(reason), failureStage = "lowering", catalogueIssues = listOf(reason))
                }
                val trigger = AbilityDefinition("battlecry-discount", AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn()),
                    program = EffectProgram(listOf(Effect.GrantTavernBattlecryDiscount(amount, if (golden) 2 else 1))))
                return ParsedCard(tags, listOf(ParsedAbility("triggered", trigger)), emptyList(), dependencies = setOf(discount), syntaxParsed = true)
            }
            discount -> {
                if (card.text != "你接下来的战吼随从消耗减少。") return null
                AuraDefinition(EntitySelector.TavernBattlecryBuyButtons, EnchantmentDefinition(discount, mapOf("COST" to -1)), multiplier = amount)
            }
            "BG37_Giant_402" -> {
                val coins = if (golden) 2 else 1
                if (card.text != "酒馆中<b>战吼</b>随从消耗的铸币减少（${coins}）枚。") return null
                AuraDefinition(EntitySelector.TavernBattlecryBuyButtons, EnchantmentDefinition(card.cardId, mapOf("COST" to -coins)))
            }
            else -> return null
        }
        val ability = AbilityDefinition("battlecry-price", AbilityKindEnum.AURA, condition = RuleCondition.InFriendlyRecruit, aura = aura)
        return ParsedCard(tags, emptyList(), emptyList(), auras = listOf(ability), syntaxParsed = true)
    }
}
