package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.CardDefinition
import club.xiaojiawei.hs.sdk.CardDefinitions

/**
 * 通过宿主的只读连接查询插件静态卡牌资料。
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class CardDefinitionQuery(private val open: () -> RuleDatabase.Connection) {
    val definitions: CardDefinitions = CardDefinitions.querying(
        all = { query() },
        byCardId = { query(" WHERE cardId = ?", listOf(it)) },
        byDbfId = { query(" WHERE dbfId = ?", listOf(it.toString())) },
        battlegroundsPool = ::battlegroundsMinionPool,
    )

    private fun battlegroundsMinionPool(): Map<CardId, Set<CardRaceEnum>> = open().use { connection ->
        connection.query(POOL_QUERY) { rows ->
            buildMap {
                while (rows.next()) {
                    val id = requireNotNull(rows.getString("cardId"))
                    val subsets = rows.getString("subsets")
                    put(id, subsets?.split(',')?.mapTo(mutableSetOf()) { poolRaces.getValue(it.toInt()) }.orEmpty())
                }
            }
        }
    }

    fun checkQuery() {
        open().use { connection ->
            connection.query("$SELECT LIMIT 0") { it.next() }
        }
    }

    private fun query(where: String = "", arguments: List<String> = emptyList()): List<CardDefinition> =
        open().use { connection ->
            connection.query("$SELECT$where ORDER BY cardId, dbfId", arguments) { rows ->
                buildList {
                    while (rows.next()) {
                        add(
                            CardDefinition(
                                cardId = rows.getString("cardId"),
                                dbfId = rows.getString("dbfId")?.toInt(),
                                name = rows.getString("name"),
                                attack = rows.getString("attack")?.toInt(),
                                health = rows.getString("health")?.toInt(),
                                cost = rows.getString("cost")?.toInt(),
                                text = rows.getString("text"),
                                type = rows.getString("type"),
                                cardSet = rows.getString("cardSet"),
                            )
                        )
                    }
                }
            }
        }

    private companion object {
        const val SELECT = "SELECT cardId, dbfId, name, attack, health, cost, text, type, cardSet FROM cards"
        val poolRaces = mapOf(
            1591 to CardRaceEnum.DRAGON, 1592 to CardRaceEnum.MURLOC, 1593 to CardRaceEnum.DEMON,
            1594 to CardRaceEnum.BEAST, 1595 to CardRaceEnum.MECHANICAL, 1596 to CardRaceEnum.PIRATE,
            1688 to CardRaceEnum.ELEMENTAL, 1845 to CardRaceEnum.QUILBOAR, 2272 to CardRaceEnum.NAGA,
            2347 to CardRaceEnum.UNDEAD, 2630 to CardRaceEnum.TOTEM, 4757 to CardRaceEnum.ABERRATION,
        )
        val POOL_QUERY = """
            SELECT c.cardId, group_concat(r.tagId) AS subsets
            FROM card_tags p JOIN cards c ON c.cardId = p.cardId
            LEFT JOIN card_tags r ON r.cardId = c.cardId AND r.tagId IN (${poolRaces.keys.joinToString()})
                AND r.isReference = 0 AND r.value = 1
            WHERE c.type = 'MINION' AND p.tagId = 1456 AND p.isReference = 0 AND p.value = 1
            GROUP BY c.cardId
        """.trimIndent()
    }
}
