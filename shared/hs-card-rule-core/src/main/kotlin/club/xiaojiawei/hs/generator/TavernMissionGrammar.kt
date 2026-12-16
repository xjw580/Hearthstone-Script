package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.AbilityDefinition
import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EffectProgram
import club.xiaojiawei.hs.sdk.cards.EventKindEnum
import club.xiaojiawei.hs.sdk.cards.TriggerSpec

/**
 * 酒馆随从使命卡文与事件规则的转换
 * @author 肖嘉威
 * @date 2026/12/2 17:23
 */
internal object TavernMissionGrammar {
    private val markup = Regex("""</?[bi]>|\[x]|\s+""")
    private val remaining = Regex("""（还剩\{0\}[张个点次]！）$""")
    private val slot = Regex("""\{(\d+)\}""")

    private class Mission(val text: String, vararg val events: EventKindEnum, val rewardCard: String? = null)

    private fun mission(id: String, golden: Boolean): Mission? {
        val cards = if (golden) "两张" else "一张"
        return when (id) {
            "BG30_103" -> Mission(
                "一旦本随从在战斗中存活，获取${if (golden) "2份" else "一份"}三连奖励。",
                EventKindEnum.TAVERN_COMBAT_ENDED, rewardCard = "TB_BaconShop_Triples_01"
            )

            "BG35_814" -> Mission(
                "一旦本随从的攻击力达到{0}点，永久获得圣盾。",
                EventKindEnum.SUMMONED,
                EventKindEnum.MINION_ATTACK_CHANGED
            )

            "BG36_763" -> Mission("一旦本随从造成{1}点伤害，获取${cards}点金之触。", EventKindEnum.DAMAGED, rewardCard = "BG28_830")
            "BG37_001" -> Mission(
                "购买{1}张牌，即可发现${if (golden) "两个" else "一个"}等级4的随从。",
                EventKindEnum.TAVERN_CARD_BOUGHT
            )

            "BG37_008" -> Mission("一旦本随从被攻击{1}次，随机获取${cards}金色恶魔牌。", EventKindEnum.ATTACK_DECLARED)
            "BG37_037" -> Mission(
                "一旦对本随从施放{1}个法术，你的鲜血宝石在本局对战中使随从额外获得+{2}/+{3}。",
                EventKindEnum.TAVERN_SPELL_CAST,
                EventKindEnum.BLOOD_GEM_PLAYED
            )

            "BG37_042" -> Mission(
                "一旦{2}个友方随从死亡，在本局对战中你的亡灵拥有+{1}攻击力，无论它们在哪。",
                EventKindEnum.TAVERN_FRIENDLY_MINION_DIED
            )

            "BG37_170" -> Mission(
                "对本随从磁力吸附{1}个机械即可使本随从属性值${if (golden) "变为三倍" else "翻倍"}。",
                EventKindEnum.MAGNETIZED
            )

            "BG37_180" -> Mission(
                "一旦{1}个友方随从失去圣盾，随机获取${if (golden) "四张" else "两张"}磁力机械牌。",
                EventKindEnum.DIVINE_SHIELD_LOST
            )

            "BG37_314" -> Mission(
                "在你的回合结束时本随从具有{0}点或以上攻击力，即可使你的铸币上限提高{1}枚。",
                EventKindEnum.TURN_ENDED
            )

            "BG37_324" -> Mission("一旦本随从造成{1}点伤害，随机获取${cards}等级7的随从牌。", EventKindEnum.DAMAGED)
            "BG37_400" -> Mission("填满你的战队，即可使你的随从永久获得+{1}/+{2}。", EventKindEnum.SUMMONED)
            "BG37_516" -> Mission(
                "将{1}张牌置入你的手牌，即可使你的酒馆法术在本局对战中使随从额外获得+{2}/+{3}。",
                EventKindEnum.HAND_CARD_ADDED
            )

            "BG37_863" -> Mission("一旦本随从受到{1}点伤害，获取${cards}布莱恩的好戏。", EventKindEnum.DAMAGED, rewardCard = "BGS_Treasures_030")
            "BG37_886" -> Mission(
                "一旦友方随从获得额外关键词总计{1}次，获取${cards}惊喜元素。",
                EventKindEnum.BONUS_KEYWORD_GAINED, rewardCard = "BG26_175"
            )

            else -> null
        }
    }

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        val text = card.text ?: return null
        if (card.type != "MINION" || card.cardSet != "1453" || "使命：" !in text) return null
        val rule = mission(card.cardId.removeSuffix("_G"), card.cardId.endsWith("_G")) ?: return null
        val variants = text.replace(markup, "").split('@')
        if (variants.size != 2) return null
        val primary = variants.first().replace(remaining, "")
        if (variants.last() != primary + "（已完成！）") return null
        val clauses = primary.split("使命：")
        if (clauses.size != 2 || clauses.last() != rule.text) return null
        val parameters =
            slot.findAll(variants.first()).map { "TAG_SCRIPT_DATA_NUM_${it.groupValues[1].toInt() + 1}" }.toSet()
        val missing = parameters - card.scriptStats.keys
        if (missing.isNotEmpty()) {
            val reason = "使命缺少印刷参数：${missing.joinToString()}"
            return ParsedCard(
                emptyMap(),
                emptyList(),
                listOf(reason),
                failureStage = "lowering",
                catalogueIssues = listOf(reason)
            )
        }
        if (rule.rewardCard != null && catalogue.cardById(rule.rewardCard) == null) {
            val reason = "使命奖励缺少卡库记录：${rule.rewardCard}"
            return ParsedCard(emptyMap(), emptyList(), listOf(reason), failureStage = "lowering", catalogueIssues = listOf(reason))
        }
        val prefix = CardTextParser.parse(card.copy(text = clauses.first()), catalogue)
        if (prefix.reasons.isNotEmpty()) return prefix
        val triggers = rule.events.map { event ->
            ParsedAbility(
                "triggered", AbilityDefinition(
                    "mission-${event.name}", AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(event), program = EffectProgram(listOf(Effect.AdvanceTavernMission))
                )
            )
        }
        return prefix.copy(
            tags = prefix.tags + card.scriptStats.mapValues { it.value.toString() },
            abilities = prefix.abilities + triggers,
            dependencies = prefix.dependencies + listOfNotNull(rule.rewardCard)
        )
    }
}
