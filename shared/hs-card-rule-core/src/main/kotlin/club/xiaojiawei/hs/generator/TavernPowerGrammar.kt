package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 时空商店英雄技能与相应购买法术的卡文规则
 * @author 肖嘉威
 * @date 2026/12/2 18:17
 */
internal object TavernPowerGrammar {
    private val markup = Regex("</?[bi]>|\\s+")
    private val grant = Regex("购买时施放将“([^”]+)”变为你的第二英雄技能。")
    private val triple = Regex("""在你购买总计(\d+)级的卡牌后，获取一份三连奖励。（还剩@级！）""")
    private val shop = Regex("在第(\\d+)回合，(选择一项大型饰品并购买|前往大型时空扭曲)。")

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453") return null
        val text = card.text?.replace(markup, "") ?: return null
        val tags = mutableMapOf<String, String>()
        var dependencies = emptySet<String>()
        val ability = when {
            card.type == "BATTLEGROUND_SPELL" && card.grantedPowerDbfId != null -> {
                val name = grant.matchEntire(text)?.groupValues?.get(1) ?: return null
                val power = catalogue.tavernPower(name, card.grantedPowerDbfId) ?: return null
                tags["CASTS_WHEN_BOUGHT"] = "1"
                dependencies = setOf(power.cardId)
                ParsedAbility("onPlay", AbilityDefinition("second-power", AbilityKindEnum.PLAY,
                    program = EffectProgram(listOf(Effect.SetSecondTavernPower(power.cardId)))))
            }
            card.type == "BATTLEGROUND_SPELL" && text == "购买时施放在你的下一次时空扭曲中额外获得1枚时光标记。" -> {
                tags["CASTS_WHEN_BOUGHT"] = "1"
                ParsedAbility("onPlay", AbilityDefinition("investment", AbilityKindEnum.PLAY,
                    program = EffectProgram(listOf(Effect.InvestNextChronum))))
            }
            card.type == "BATTLEGROUND_SPELL" && text == "购买时施放获得{0}点护甲值。" -> {
                val armor = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
                tags["CASTS_WHEN_BOUGHT"] = "1"
                ParsedAbility("onPlay", AbilityDefinition("stockpile", AbilityKindEnum.PLAY,
                    program = EffectProgram(listOf(Effect.GainArmor(EntitySelector.Hero(SideEnum.FRIENDLY), armor)))))
            }
            card.type != "HERO_POWER" -> return null
            triple.matches(text) -> {
                val required = triple.matchEntire(text)!!.groupValues[1].toInt()
                tags["TAG_SCRIPT_DATA_NUM_1"] = required.toString()
                dependencies = setOf(catalogue.cardById("TB_BaconShop_Triples_01")?.cardId ?: return null)
                ParsedAbility("triggered", AbilityDefinition("purchase-tiers", AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(EventKindEnum.TAVERN_CARD_BOUGHT, RuleCondition.InFriendlyRecruit),
                    program = EffectProgram(listOf(Effect.AdvanceTavernPurchaseTiers(required)))))
            }
            text == "投一枚6面骰，获得等量的铸币。（在相应数量的回合内无法再次使用！）" -> {
                dependencies = setOf(catalogue.cardById("BG28_HERO_400p2")?.cardId ?: return null)
                ParsedAbility("activated", AbilityDefinition("roll", AbilityKindEnum.ACTIVATED,
                    program = EffectProgram(listOf(Effect.RollTavernGoldDie))))
            }
            card.cardId == "BG28_HERO_400p2" && text == "投一枚6面骰，获得等量的铸币。（@回合后可以再次使用！）" -> {
                dependencies = setOf(catalogue.cardById("BG28_HERO_400p")?.cardId ?: return null)
                ParsedAbility("triggered", AbilityDefinition("cooldown", AbilityKindEnum.TRIGGER,
                    condition = RuleCondition.ControllerTurn(), trigger = TriggerSpec(EventKindEnum.TURN_STARTED),
                    program = EffectProgram(listOf(Effect.RestoreTavernGoldDie))))
            }
            text == "每局对战限一次。召唤一个友方随从的一个完全相同的复制。@每局对战限一次。召唤一个友方随从的一个完全相同的复制。（时空扭曲随从除外。）" -> {
                tags["TAVERN_POWER_ONCE_PER_GAME"] = "1"
                val ordinary = RuleCondition.Not(RuleCondition.HasTag(EntitySelector.Self, "BACON_TIMEWARPED", "1"))
                val target = TargetSpec("target", EntitySelector.Filtered(EntitySelector.Minions(SideEnum.FRIENDLY), ordinary))
                ParsedAbility("activated", AbilityDefinition("clone", AbilityKindEnum.ACTIVATED, listOf(target),
                    EffectProgram(listOf(Effect.Copy(EntitySelector.Chosen("target"))))))
            }
            else -> {
                val primary = text.substringBefore("（")
                val match = shop.matchEntire(primary) ?: return null
                val trinkets = match.groupValues[2].contains("饰品")
                val completed = if (trinkets) "已完成" else "已结束"
                if (text != "${primary}（还剩{0}回合！）@${primary}（${completed}！）") return null
                val turn = match.groupValues[1].toInt()
                ParsedAbility("triggered", AbilityDefinition("shop", AbilityKindEnum.TRIGGER,
                    condition = RuleCondition.ControllerTurn(), trigger = TriggerSpec(EventKindEnum.TURN_STARTED),
                    program = EffectProgram(listOf(Effect.OpenTavernPowerShop(turn, trinkets)))))
            }
        }
        return ParsedCard(tags, listOf(ability), emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
