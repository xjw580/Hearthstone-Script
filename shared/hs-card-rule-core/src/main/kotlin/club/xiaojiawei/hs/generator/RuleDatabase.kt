package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.generator.DatabaseCardRules.ParsedDatabaseCard
import club.xiaojiawei.hs.sdk.CardDefinition
import club.xiaojiawei.hs.sdk.SpellTypeEnum
import club.xiaojiawei.hs.sdk.cards.CardScriptData
import club.xiaojiawei.hs.sdk.cards.RuleSet
import club.xiaojiawei.hs.sdk.cards.TavernStartingHero
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.Closeable
import java.io.IOException

/**
 * 从只读 SQLite 资料库读取规则索引、卡牌属性及关联卡
 * @author 肖嘉威
 * @date 2026/11/25 01:28
 */
class RuleDatabase(
    private val open: () -> Connection,
) {
    /**
     * 一次只读数据库访问，关闭时释放连接或引用。
     */
    interface Connection : Closeable {
        /**
         * 执行带绑定参数的查询，在回调结束后关闭结果集。
         */
        fun <T> query(sql: String, arguments: Collection<String> = emptyList(), read: (Rows) -> T): T
    }

    /**
     * 在查询回调期间有效的结果集。
     */
    interface Rows {
        /**
         * 将游标移到下一行，返回是否有数据。
         */
        fun next(): Boolean

        /**
         * 读取当前行的列值，SQL NULL 返回 null。
         */
        fun getString(column: String): String?
    }

    companion object {
        const val DEFAULT_FILE_NAME = "hs_cards.db"

        private val json = ObjectMapper()
        private val spellSchools = mapOf(
            "ARCANE" to 1, "FIRE" to 2, "FROST" to 3, "NATURE" to 4, "HOLY" to 5, "SHADOW" to 6, "FEL" to 7,
            "PHYSICAL_COMBAT" to 8, "TAVERN" to 9, "SPELLCRAFT" to 10, "LESSER_TRINKET" to 11,
            "GREATER_TRINKET" to 12, "UPGRADE" to 13,
        )

        /**
         * 判断英雄技能是否定向增加随从属性。
         */
        fun isTargetedHeroPowerStatBuff(card: CardDefinition): Boolean =
            card.type == "HERO_POWER" && SpellClassifier.isTargetedHeroPowerStatBuff(card.text)

        /**
         * 判断酒馆法术是否为随从增益。
         */
        fun isBattlegroundsMinionBuff(card: CardDefinition): Boolean =
            SpellClassifier.isBattlegroundsMinionBuff(card.type, card.text)
    }

    private fun Connection.hasTags() =
        query("SELECT 1 FROM sqlite_master WHERE type='table' AND name='card_tags'") { it.next() }

    /**
     * 按英雄卡号查找酒馆开局生命、印刷护甲和英雄技能。缺少唯一技能关联时返回 null。
     * 若当前大厅分配了不同的护甲，可在选将结果中覆盖 armor。
     */
    fun tavernStartingHero(cardId: String): TavernStartingHero? = open().use { connection ->
        if (!connection.hasTags()) return@use null
        connection.query("""
            SELECT h.health, p.cardId AS powerId, COALESCE(a.value, 0) AS armor FROM cards h
            JOIN card_tags t ON t.cardId=h.cardId AND t.tagId=380
            JOIN cards p ON p.dbfId=t.value AND p.type='HERO_POWER' AND p.cardSet=h.cardSet
            LEFT JOIN card_tags a ON a.cardId=h.cardId AND a.tagId=292
            WHERE h.cardId=? AND h.cardSet='1453' AND h.type='HERO' AND h.health>0
        """.trimIndent(), listOf(cardId)) { rows ->
            if (!rows.next()) return@query null
            val hero = TavernStartingHero(cardId, requireNotNull(rows.getString("powerId")),
                requireNotNull(rows.getString("health")).toInt(), requireNotNull(rows.getString("armor")).toInt())
            if (rows.next()) null else hero
        }
    }

    /**
     * 登记卡库规则，在首次按 ID 读取时构造对应规则。
     * 连接工厂在此规则集的使用期间应始终读取同一份卡库。
     */
    fun lazyRules(): RuleSet {
        val tavernSpells = mutableMapOf<String, Int>()
        val (cardIds, forms) = open().use { connection ->
            connection.query("SELECT cardId,type,spellSchool,dbfId FROM cards ORDER BY cardId") { rows ->
                buildSet {
                    while (rows.next()) {
                        val id = rows.getString("cardId")
                        if (!CardTextParser.supportsType(id, rows.getString("type"))) continue
                        if (id.isNullOrBlank() || !add(id)) throw IOException("数据库包含空卡牌 ID 或重复卡牌 ID：$id")
                        if (rows.getString("type") == "BATTLEGROUND_SPELL" && rows.getString("spellSchool") in setOf(
                                "9",
                                "TAVERN"
                            )
                        )
                            rows.getString("dbfId")?.toIntOrNull()?.takeIf { it > 0 }?.let { tavernSpells[id] = it }
                    }
                }
            } to tavernForms(connection)
        }
        return DatabaseCardRules.lazyRules(cardIds, tavernSpells) { id -> parseCards(setOf(id), forms).first() }
    }

    /**
     * 从只读卡库查询一张卡牌并按其效果描述分类。
     */
    fun classifySpell(cardId: String): SpellTypeEnum = open().use { connection ->
        connection.query("SELECT type,text FROM cards WHERE cardId=?", listOf(cardId)) { rows ->
            if (!rows.next()) throw IOException("数据库中不存在卡牌：$cardId")
            val result = SpellClassifier.classify(rows.getString("type"), rows.getString("text"))
            if (rows.next()) throw IOException("数据库包含重复卡牌 ID：$cardId")
            result
        }
    }

    /**
     * 渲染选定的卡牌规则，供桌面生成工具输出或编译。
     */
    fun generateSources(packageName: String, cardIds: Set<String>, collectCatalogueIssues: Boolean): RuleSourceBundle =
        RuleSourceGenerator.generate(this, packageName, cardIds, collectCatalogueIssues)

    private fun tavernForms(connection: Connection): Map<String, TavernForm> {
        if (!connection.hasTags()) return emptyMap()
        val matches = mutableMapOf<String, MutableList<TavernForm>>()
        val sql = """
            SELECT b.cardId AS base, g.cardId AS golden, b.dbfId AS baseDbf, g.dbfId AS goldenDbf FROM card_tags up
            JOIN cards b ON b.cardId = up.cardId AND b.type = 'MINION'
            JOIN cards g ON g.dbfId = up.value AND g.type = 'MINION' AND g.cardId != b.cardId
            JOIN card_tags rev ON rev.cardId = g.cardId AND rev.tagId = 1471 AND rev.value = b.dbfId
            WHERE up.tagId = 1429
        """.trimIndent()
        connection.query(sql) { rows ->
            while (rows.next()) {
                val base = requireNotNull(rows.getString("base"))
                val golden = requireNotNull(rows.getString("golden"))
                matches.getOrPut(base) { mutableListOf() }.add(
                    TavernForm(
                        golden,
                        "BACON_TRIPLE_UPGRADE_MINION_ID",
                        requireNotNull(rows.getString("goldenDbf")).toInt()
                    )
                )
                matches.getOrPut(golden) { mutableListOf() }.add(
                    TavernForm(
                        null,
                        "BACON_TRIPLED_BASE_MINION_ID",
                        requireNotNull(rows.getString("baseDbf")).toInt(),
                        baseCardId = base,
                    )
                )
            }
        }
        return matches.mapNotNull { (id, values) ->
            values.singleOrNull()?.takeIf { it.goldenCardId == null || matches[it.goldenCardId]?.size == 1 }
                ?.let { id to it }
        }.toMap()
    }

    /**
     * 检查卡库能否执行规则查询。
     */
    fun checkCardQuery() {
        open().use { connection ->
            val select = selectCards(connection.hasTags())
            connection.query("$select LIMIT 0") { rows -> rows.next() }
        }
    }

    private fun selectCards(hasTags: Boolean): String {
        val scriptStats = if (hasTags) """
        CASE WHEN (type = 'BATTLEGROUND_SPELL' OR cardSet = '1453') AND (instr(text, '{') > 0 OR instr(text, '等级@') > 0)
            OR cardSet = '1586' AND type = 'MINION' AND (instr(text, '@') > 0 OR instr(text, '{') > 0) THEN
            (SELECT group_concat(tagId || ':' || COALESCE(value, 0)) FROM card_tags t
             WHERE t.cardId = cards.cardId AND t.isReference = 0 AND t.tagId IN (${CardScriptData.tagIds.joinToString()}))
        END
    """.trimIndent() else "NULL"
        val tavernTier = if (hasTags) """
        CASE WHEN type = 'BATTLEGROUND_SPELL' OR type = 'MINION' AND cardSet = '1453' THEN
            (SELECT value FROM card_tags t WHERE t.cardId = cards.cardId AND t.tagId = 1440 AND t.isReference = 0 AND t.value > 0)
        END
    """.trimIndent() else "NULL"
        val tavernPremium = if (hasTags) """
        CASE WHEN type = 'MINION' AND cardSet = '1453' THEN
            COALESCE((SELECT value FROM card_tags t WHERE t.cardId = cards.cardId AND t.tagId = 12), 0)
        END
    """.trimIndent() else "NULL"
        val secret = if (hasTags) """
        CASE WHEN type = 'SPELL' THEN
            (SELECT MAX(CASE WHEN t.tagId = 219 AND t.isKeyword = 1 THEN t.value ELSE 0 END)
             FROM card_tags t WHERE t.cardId = cards.cardId)
        END
    """.trimIndent() else "NULL"
        val deckActionCost = if (hasTags) """
        (SELECT t.value FROM card_tags t WHERE t.cardId = cards.cardId AND t.tagId = 1743 AND t.isReference = 0)
    """.trimIndent() else "NULL"
        val overloadKeyword = if (hasTags) """
        (SELECT CASE WHEN t.value > 0 AND (t.isKeyword = 1 OR t.isReference = 0) THEN 1 ELSE 0 END
         FROM card_tags t WHERE t.cardId = cards.cardId AND t.tagId = 215)
    """.trimIndent() else "NULL"
        val tavernAbilities = if (hasTags) """
        CASE WHEN type IN ('MINION','BATTLEGROUND_SPELL','SPELL') AND cardSet = '1453' THEN
            (SELECT group_concat(tagId) FROM card_tags t WHERE t.cardId = cards.cardId
             AND t.value > 0 AND (
                t.tagId IN (1456, 2911, 4254, 4466, 4467, 4502, 4503, 4855) AND t.isReference = 0 OR
                cards.type = 'MINION' AND t.isKeyword = 1 AND
                    (t.tagId IN (217, 218) OR t.tagId = 3744 AND instr(cards.text, '等级@') > 0)))
        END
    """.trimIndent() else "NULL"
        val rarity = if (hasTags) """
        CASE WHEN type = 'MINION' THEN
            (SELECT value FROM card_tags t WHERE t.cardId = cards.cardId AND t.tagId = 203 AND t.isReference = 0)
        END
    """.trimIndent() else "NULL"
        val spellcraft = if (hasTags) """
        CASE WHEN type = 'MINION' AND cardSet = '1453' AND instr(text, '塑造法术') > 0 THEN
            (SELECT CASE WHEN COUNT(*) = 1 THEN MIN(s.cardId) END FROM card_tags t
             JOIN cards s ON s.dbfId = t.value AND s.type = 'SPELL' AND s.cardSet = '1453' AND s.spellSchool IN ('10', 'SPELLCRAFT')
             WHERE t.cardId = cards.cardId AND t.tagId = 2359 AND t.isReference = 0)
        END
    """.trimIndent() else "NULL"

        val originalCardId = if (hasTags) """
            CASE WHEN cardSet = '1637' THEN
                (SELECT MIN(original.cardId) FROM card_tags t
                 JOIN card_tags copy ON copy.cardId = t.cardId AND copy.tagId = 1413
                     AND copy.isReference = 0 AND copy.value = t.value
                 JOIN (SELECT dbfId, MIN(cardId) AS cardId FROM cards GROUP BY dbfId HAVING COUNT(*) = 1)
                     original ON original.dbfId = t.value
                 WHERE t.cardId = cards.cardId AND t.tagId = 858 AND t.isReference = 0 AND t.value > 0
                 GROUP BY t.cardId HAVING COUNT(*) = 1)
            END
        """.trimIndent() else "NULL"

        fun printedTag(id: Int) = if (hasTags)
            "(SELECT value FROM card_tags t WHERE t.cardId = cards.cardId AND t.tagId = $id AND t.isReference = 0)"
        else "NULL"

        val minionStates = if (hasTags) """
        CASE WHEN type = 'MINION' AND cardSet IS NOT '1453' THEN
            (SELECT MAX(CASE WHEN tagId = 1518 THEN value ELSE 0 END) || ',' ||
                    MAX(CASE WHEN tagId = 448 THEN value ELSE 0 END)
             FROM card_tags t WHERE t.cardId = cards.cardId AND isReference = 0 AND tagId IN (202, 448, 1518)
             GROUP BY t.cardId HAVING MAX(CASE WHEN tagId = 202 AND value = 4 THEN 1 ELSE 0 END) = 1)
        END
    """.trimIndent() else "NULL"
        return "SELECT cardId,name,type,cost,attack,health,text,spellSchool,dbfId,cardSet,races,relatedCardIds," +
                "$minionStates AS minionStates, CASE WHEN cardSet = '1586' AND type = 'MINION' THEN ${
                    printedTag(
                        1666
                    )
                } END AS mercenaryRole, " +
                "${printedTag(199)} AS cardClass, ${printedTag(476)} AS multipleClasses, " +
                "$spellcraft AS spellcraft, $rarity AS rarity, $originalCardId AS originalCardId, " +
                "CASE WHEN type='MINION' AND cardSet='1453' AND ${printedTag(4089)}=1 THEN COALESCE(${printedTag(4090)}, 0) END AS tavernActivationCost, " +
                "CASE WHEN type='BATTLEGROUND_SPELL' AND ${printedTag(4502)}=1 THEN ${printedTag(2519)} END AS grantedPowerDbfId, " +
                "$overloadKeyword AS overloadKeyword, $deckActionCost AS deckActionCost, " +
                "$scriptStats AS scriptStats, $tavernTier AS tavernTier, $tavernPremium AS tavernPremium, $secret AS secret, $tavernAbilities AS tavernAbilities FROM cards"
    }

    internal fun parseCards(
        cardIds: Set<String>, knownForms: Map<String, TavernForm>? = null,
        skippedIssues: MutableList<CatalogueIssue>? = null,
    ): List<ParsedDatabaseCard> =
        open().use { connection ->
            val forms = knownForms ?: tavernForms(connection)
            val hasTags = connection.hasTags()
            val select = selectCards(hasTags)

            fun query(where: String, arguments: Collection<String>): List<DatabaseCard> =
                connection.query("$select $where ORDER BY cardId", arguments) { rows ->
                    val ids = mutableSetOf<String>()
                    buildList {
                        while (rows.next()) {
                            val id = rows.getString("cardId")
                            val type = rows.getString("type")
                            val selected = CardTextParser.supportsType(id, type) || id in cardIds
                            if (!selected && skippedIssues == null) continue
                            if (id.isNullOrBlank() || !ids.add(id)) throw IOException("数据库包含空卡牌 ID 或重复卡牌 ID：$id")
                            if (selected) add(readCard(rows, forms[id]))
                            else CatalogueIssue.fromDescription(
                                id,
                                rows.getString("name"),
                                type,
                                rows.getString("text")
                            )
                                ?.let { skippedIssues?.add(it) }
                        }
                    }
                }

            fun yseraMinionIds(): List<String> {
                if (!hasTags) return emptyList()
                return connection.query(
                    """
                SELECT c.cardId FROM cards c JOIN card_tags t ON c.cardId = t.cardId
                WHERE c.type = 'MINION' AND t.tagId = 4392 AND t.value = 1 AND t.isReference = 0
                ORDER BY c.cardId
            """.trimIndent()
                ) { rows -> buildList { while (rows.next()) add(requireNotNull(rows.getString("cardId"))) } }
            }

            fun darkmoonPrizes(tier: Int): List<String> {
                if (!hasTags) return emptyList()
                return connection.query(
                    """SELECT c.cardId FROM cards c JOIN card_tags t ON t.cardId = c.cardId
                       WHERE c.cardSet = '1453' AND c.type = 'SPELL' AND t.tagId = 1735
                         AND t.isReference = 0 AND t.value = CAST(? AS INTEGER) ORDER BY c.cardId""",
                    listOf(tier.toString())
                ) { rows -> buildList { while (rows.next()) add(requireNotNull(rows.getString("cardId"))) } }
            }

            val catalogue = if (cardIds.isEmpty()) CardReferenceCatalog(
                query("", emptyList()),
                queryYseraMinionIds = ::yseraMinionIds, queryDarkmoonPrizes = ::darkmoonPrizes
            )
            else {
                fun byIds(requested: Collection<String>) = requested.chunked(500).flatMap { ids ->
                    query("WHERE cardId IN (${ids.joinToString { "?" }})", ids)
                }
                CardReferenceCatalog(
                    byIds(cardIds),
                    { name -> query("WHERE name=?", listOf(name)) },
                    ::byIds,
                    ::yseraMinionIds, ::darkmoonPrizes
                )
            }
            DatabaseCardRules.parseCards(catalogue, cardIds)
        }

    private fun readCard(rows: Rows, tavernForm: TavernForm?): DatabaseCard {
        val id = requireNotNull(rows.getString("cardId"))
        val dbfId = rows.getString("dbfId")?.toInt()
        fun stat(field: String): Int? {
            val raw = rows.getString(field) ?: return null
            return raw.toIntOrNull()?.takeIf { it >= 0 } ?: throw IOException("$id 的 $field 不是有效整数")
        }

        val school = rows.getString("spellSchool")
        val schoolValue = school?.let {
            spellSchools[it] ?: it.toIntOrNull()?.takeIf { number -> number >= 0 }
            ?: throw IOException("$id 的 spellSchool 不是有效法术派系：$it")
        }

        fun strings(column: String): List<String>? = rows.getString(column)?.let { encoded ->
            val array = json.readTree(encoded)?.takeIf { it.isArray }?.map { it.textValue() }
            if (array == null || array.any { it.isNullOrBlank() })
                throw IOException("$id 的 $column 不是有效字符串数组")
            array.filterNotNull()
        }

        val type = rows.getString("type")
        val races = if (type == "MINION") strings("races")?.mapTo(linkedSetOf()) { name ->
            CardRaceEnum.fromTag(name)
                .takeUnless { it in setOf(CardRaceEnum.INVALID, CardRaceEnum.UNKNOWN, CardRaceEnum.BLANK) }
                ?: throw IOException("卡牌 $id 包含未知种族：$name")
        } else null
        return DatabaseCard(
            id,
            rows.getString("name"),
            type,
            stat("cost"),
            stat("attack"),
            stat("health"),
            rows.getString("text"),
            schoolValue,
            dbfId,
            rows.getString("cardSet"),
            races,
            strings("relatedCardIds").orEmpty().toSet(),
            rows.getString("scriptStats")?.let { encoded ->
                val values = encoded.split(',').associate { it.substringBefore(':') to it.substringAfter(':').toInt() }
                buildMap {
                    CardScriptData.tagIds.forEachIndexed { index, tagId ->
                        values[tagId]?.let { put("TAG_SCRIPT_DATA_NUM_${index + 1}", it) }
                    }
                }
            }.orEmpty(),
            printedTavernAbilities = rows.getString("tavernAbilities")?.let { encoded ->
                encoded.split(',').mapTo(linkedSetOf()) { tag ->
                    when (tag.toInt()) {
                        217 -> "DEATHRATTLE"
                        218 -> "BATTLECRY"
                        2911 -> "BACON_COSTS_HEALTH_TO_BUY"
                        4502 -> "CASTS_WHEN_BOUGHT"
                        1456, 4254, 4466, 4467, 4503, 4855 -> tag
                        else -> "END_OF_TURN_TRIGGER"
                    }
                }
            }.orEmpty(),
            spellcraft = rows.getString("spellcraft"),
            printedMinionStates = rows.getString("minionStates")?.let { encoded ->
                mapOf("DORMANT" to encoded.substringBefore(','), "UNTOUCHABLE" to encoded.substringAfter(','))
            }.orEmpty(),
            rarity = rows.getString("rarity")?.toInt(),
            cardClass = rows.getString("cardClass")?.toInt(),
            multipleClasses = rows.getString("multipleClasses")?.toInt(),
            originalCardId = rows.getString("originalCardId"),
            mercenaryRole = rows.getString("mercenaryRole")?.toInt(),
            tavernForm = tavernForm,
            secret = rows.getString("secret")?.toInt(),
            overloadKeyword = rows.getString("overloadKeyword")?.toInt(),
            deckActionCost = rows.getString("deckActionCost")?.toInt(),
            tavernTier = rows.getString("tavernTier")?.toInt(),
            tavernActivationCost = rows.getString("tavernActivationCost")?.toInt(),
            grantedPowerDbfId = rows.getString("grantedPowerDbfId")?.toInt(),
            tavernPremium = rows.getString("tavernPremium")?.toInt()?.let { printed ->
                if (tavernForm?.tag == "BACON_TRIPLED_BASE_MINION_ID") 1 else printed
            },
        )
    }
}
