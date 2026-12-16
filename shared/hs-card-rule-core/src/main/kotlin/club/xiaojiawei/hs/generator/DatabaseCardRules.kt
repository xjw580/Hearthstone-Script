package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.RuleSet
import java.io.IOException

/**
 * 解析卡牌资料及其规则依赖，并在首次查询时构造 SDK 定义
 * @author 肖嘉威
 * @date 2026/11/25 01:28
 */
internal object DatabaseCardRules {
    fun lazyRules(cardIds: Set<String>, tavernSpells: Map<String, Int>, load: (String) -> ParsedDatabaseCard): RuleSet =
        RuleSet.lazy("database", cardIds, tavernSpells) { id ->
            val (card, parsed) = load(id)
            parsed.toDefinition(card)
        }

    data class ParsedDatabaseCard(val card: DatabaseCard, val rule: ParsedCard)

    fun parseCards(catalogue: CardReferenceCatalog, cardIds: Set<String>): List<ParsedDatabaseCard> {
        val missing = cardIds - catalogue.byId.keys
        if (missing.isNotEmpty()) throw IOException("数据库中不存在卡牌：${missing.sorted().joinToString()}")
        val cards = (if (cardIds.isEmpty()) catalogue.byId.values else cardIds.map { catalogue.byId.getValue(it) }).toMutableList()
        val included = cards.mapTo(mutableSetOf()) { it.cardId }
        val parsed = mutableListOf<ParsedCard>()
        var cursor = 0
        while (cursor < cards.size) {
            val card = cards[cursor++]
            val rule = CardTextParser.parse(card, catalogue)
            val dependencies = catalogue.cardsById(rule.dependencies)
            val missingDependencies = rule.dependencies - dependencies.map { it.cardId }.toSet()
            val result = if (missingDependencies.isEmpty()) rule else {
                val reason = "卡库缺少引用卡牌：${missingDependencies.sorted().joinToString()}"
                rule.copy(abilities = emptyList(), auras = emptyList(), reasons = rule.reasons + reason,
                    catalogueIssues = rule.catalogueIssues + reason, failureStage = "dependency")
            }
            parsed += if (card.overloadKeyword != null && result.overload == null && result.reasons.isNotEmpty()) {
                result.copy(tags = result.tags - "OVERLOAD" + ("HAS_OVERLOAD" to card.overloadKeyword.toString()))
            } else result
            dependencies.forEach { dependency ->
                if (included.add(dependency.cardId)) cards += dependency
            }
        }
        val positions = cards.mapIndexed { index, card -> card.cardId to index }.toMap()
        do {
            var changed = false
            parsed.indices.forEach { index ->
                val result = parsed[index]
                if (result.reasons.isEmpty()) {
                    val unavailable = result.dependencies.filter { parsed[positions.getValue(it)].reasons.isNotEmpty() }
                    if (unavailable.isNotEmpty()) {
                        parsed[index] = result.copy(abilities = emptyList(), auras = emptyList(),
                            reasons = listOf("引用卡牌尚未完成规则生成：${unavailable.joinToString()}"), failureStage = "dependency")
                        changed = true
                    }
                }
            }
        } while (changed)
        return cards.zip(parsed, ::ParsedDatabaseCard)
    }
}
