package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.AbilityDefinition
import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EffectProgram
import club.xiaojiawei.hs.sdk.cards.EventKindEnum
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.TriggerSpec

/**
 * 酒馆神明与秘密神明的卡文规则
 * @author 肖嘉威
 * @date 2026/12/2 17:34
 */
internal object TavernDeityGrammar {
    private val markup = Regex("</?[bi]>|\\s+")
    private const val SIGIL = "每场战斗中，在{3}个友方畸变怪死亡后，唤醒一个{1}/{2}的{5}。"

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453") return null
        val text = card.text ?: return null
        if (card.cardId == "BG_OldGod" && card.type == "SPELL" &&
            text.replace(markup, "") == "${SIGIL}（还剩{0}个！）@${SIGIL}（已完成！）"
        ) {
            val deities = listOf("克苏恩", "亚煞极", "恩佐斯").flatMap(catalogue::tavernMinionIdsNamed)
                .filter { catalogue.cardById(it)?.text?.replace(markup, "")?.startsWith("神明（{0}）。") == true }
                .toSet()
            return ParsedCard(
                mapOf("BACON_DEITY_SIGIL" to "1"),
                emptyList(),
                emptyList(),
                dependencies = deities,
                syntaxParsed = true
            )
        }
        if (card.type != "MINION" || "神明" !in text) return null
        val body = text.replace(markup, "")
        val golden = card.cardId.endsWith("_G")
        fun missingParameter(name: String): ParsedCard {
            val reason = "神明缺少印刷参数：$name"
            return ParsedCard(
                emptyMap(),
                emptyList(),
                listOf(reason),
                failureStage = "lowering",
                catalogueIssues = listOf(reason)
            )
        }

        val form = card.cardId.removeSuffix("_G")
        val stats = card.scriptStats
        val tags = stats.mapValues { it.value.toString() }.toMutableMap()
        val ability = when (form) {
            "BGFYM_000" -> {
                val amount = if (golden) "双倍属性值" else "属性值"
                if (body != "神明（{0}）。在本随从被唤醒后，使你的其他随从获得属性值，获得的总量为本随从的${amount}。") return null
                tags["TRIGGER_VISUAL"] = "1"
                ParsedAbility(
                    "triggered", AbilityDefinition(
                        "awaken", AbilityKindEnum.TRIGGER,
                        trigger = TriggerSpec(EventKindEnum.AWAKENED, RuleCondition.SourceIsEventTarget),
                        program = EffectProgram(listOf(Effect.ShareAwakenedStats(if (golden) 2 else 1)))
                    )
                )
            }

            "BGFYM_009", "BGFYM_011" -> {
                val effect = if (form == "BGFYM_009") {
                    if (body != "神明（{0}）。嘲讽。亡语：再次沉睡。在{1}个友方畸变怪（神明除外）死亡后，再次唤醒。") return null
                    tags["TAUNT"] = "1"
                    Effect.ReturnDeityToSleep(stats["TAG_SCRIPT_DATA_NUM_2"]?.takeIf { it > 0 }
                        ?: return missingParameter("TAG_SCRIPT_DATA_NUM_2"))
                } else {
                    if (body != "神明（{0}）。亡语：召唤你在本场战斗中死亡的前{1}个畸变怪，且其具有其最大属性值（神明除外）。") return null
                    Effect.SummonFallenAberrations(stats["TAG_SCRIPT_DATA_NUM_2"]?.takeIf { it > 0 }
                        ?: return missingParameter("TAG_SCRIPT_DATA_NUM_2"))
                }
                tags["DEATHRATTLE"] = "1"
                ParsedAbility(
                    "deathrattle",
                    AbilityDefinition(
                        "deathrattle",
                        AbilityKindEnum.DEATHRATTLE,
                        program = EffectProgram(listOf(effect))
                    )
                )
            }

            else -> return null
        }
        if ((stats["TAG_SCRIPT_DATA_NUM_1"] ?: 0) <= 0) return missingParameter("TAG_SCRIPT_DATA_NUM_1")
        tags["BACON_OLD_GOD"] = "1"
        return ParsedCard(tags, listOf(ability), emptyList(), syntaxParsed = true)
    }
}
