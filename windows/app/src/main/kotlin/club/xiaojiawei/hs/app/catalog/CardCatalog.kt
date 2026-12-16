package club.xiaojiawei.hs.app.catalog

import club.xiaojiawei.hs.generator.CardCatalogVersion
import club.xiaojiawei.hs.generator.CardDefinitionQuery
import club.xiaojiawei.hs.generator.JdbcRuleConnection
import club.xiaojiawei.hs.generator.RuleDatabase
import org.sqlite.SQLiteConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/**
 * 桌面卡牌资料，不替代对局中的实体观测或卡牌规则。
 * @author 肖嘉威
 * @date 2026/10/26
 */
data class CatalogCard(
    val cardId: String,
    val dbfId: Int?,
    val name: String,
    val attack: Int?,
    val health: Int?,
    val cost: Int?,
    val text: String,
    val type: String?,
    val cardSet: String?,
    val modes: Set<CardCatalog.ModeEnum> = emptySet(),
)

data class CatalogTag(val value: Int, val isReference: Boolean, val isKeyword: Boolean)

/**
 * 使用只读连接和绑定参数查询卡库，分页按卡牌标识及数据库标识排序。
 * @author 肖嘉威
 * @date 2026/10/26
 */
class CardCatalog(val path: Path) {
    enum class FieldEnum(val column: String) {
        NAME("name"),
        ID("cardId"),
        DB_ID("dbfId"),
    }

    enum class ModeEnum(val displayName: String) {
        BATTLEGROUNDS("酒馆战棋"),
        CONSTRUCTED("构筑"),
    }

    /**
     * 读取全部卡牌记录，按卡牌标识及数据库标识排序。
     */
    fun allCards(): List<CatalogCard> = query("1=1 ORDER BY cardId, dbfId", emptyList())

    fun byCardId(cardId: String): List<CatalogCard> =
        query("cardId = ? ORDER BY cardId, dbfId", listOf(cardId))

    fun byDbfId(dbfId: Int): List<CatalogCard> =
        query("dbfId = ? ORDER BY cardId, dbfId", listOf(dbfId))

    fun tags(cardId: String): Map<Int, CatalogTag> =
        open().use { connection ->
            connection.prepareStatement("SELECT tagId, value, isReference, isKeyword FROM card_tags WHERE cardId = ?").use { statement ->
                statement.setString(1, cardId)
                statement.executeQuery().use { rows ->
                    buildMap {
                        while (rows.next()) put(rows.getInt(1), CatalogTag(rows.getInt(2), rows.getBoolean(3), rows.getBoolean(4)))
                    }
                }
            }
        }

    /**
     * 根据客户端卡牌资料返回可识别的模式；空集合表示无法识别或卡牌不存在。
     * 构筑分类表示可收藏的构筑卡，不代表当前赛季或指定赛制可用。
     */
    fun modes(cardId: String): Set<ModeEnum> =
        open().use { connection ->
            connection.prepareStatement("SELECT $modeColumns FROM cards WHERE cardId = ?").use { statement ->
                statement.setString(1, cardId)
                statement.executeQuery().use { rows ->
                    if (rows.next()) rows.readModes() else emptySet()
                }
            }
        }

    fun search(
        text: String,
        field: FieldEnum = FieldEnum.NAME,
        exact: Boolean = false,
        limit: Int = 100,
        offset: Int = 0,
        mode: ModeEnum? = null,
    ): List<CatalogCard> {
        require(limit in 1..500 && offset >= 0) { "卡库分页参数无效" }
        val condition = if (exact) "${field.column} = ?" else "${field.column} LIKE ? ESCAPE '\\'"
        val value = if (exact) text else "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val modeFilter = mode?.let { " AND ${modeCondition(it)}" }.orEmpty()
        return query("$condition$modeFilter ORDER BY cardId, dbfId LIMIT ? OFFSET ?", listOf(value, limit, offset))
    }

    /**
     * 资料页的通配符查询：% 匹配任意文本，_ 匹配单个字符。
     * 模式由调用方提供；模糊搜索在两端添加 %，未勾选时保留用户输入。
     */
    fun searchPattern(
        pattern: String,
        field: FieldEnum,
        limit: Int,
        offset: Int,
        mode: ModeEnum? = null,
    ): List<CatalogCard> {
        require(limit > 0 && offset >= 0) { "查询条数必须为正数，偏移量不能为负数" }
        val modeFilter = mode?.let { " AND ${modeCondition(it)}" }.orEmpty()
        return query(
            "${field.column} LIKE ?$modeFilter ORDER BY cardId, dbfId LIMIT ? OFFSET ?",
            listOf(pattern, limit, offset),
            includeModes = true,
        )
    }

    fun byDbfIds(ids: Collection<Int>): Map<Int, CatalogCard> {
        require(ids.all { it > 0 }) { "卡牌数据库标识必须为正数" }
        return ids.distinct().chunked(400).flatMap { chunk ->
            query("dbfId IN (${chunk.joinToString(",") { "?" }}) ORDER BY cardId", chunk)
        }.associateBy { requireNotNull(it.dbfId) }
    }

    private fun query(condition: String, parameters: List<Any>, includeModes: Boolean = false): List<CatalogCard> =
        open().use { connection ->
            val extraColumns = if (includeModes) ", $modeColumns" else ""
            connection.prepareStatement("SELECT cardId,dbfId,name,attack,health,cost,text,type,cardSet$extraColumns FROM cards WHERE $condition")
                .use { statement ->
                    parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                    statement.executeQuery().use { rows ->
                        buildList {
                            while (rows.next()) add(rows.card(includeModes))
                        }
                    }
                }
        }

    private fun open(): Connection {
        check(Files.isRegularFile(path)) { "找不到卡牌数据库：$path" }
        val config = SQLiteConfig().apply { setReadOnly(true) }
        val connection = DriverManager.getConnection("jdbc:sqlite:${path.toAbsolutePath()}", config.toProperties())
        try {
            CardCatalogVersion.requireCompatible(JdbcRuleConnection(connection))
            return connection
        } catch (failure: Throwable) {
            connection.close()
            throw failure
        }
    }

    internal fun checkVersion() = open().use { Unit }

    private fun ResultSet.readModes(): Set<ModeEnum> = ModeEnum.entries.filterTo(linkedSetOf()) { getBoolean(it.name) }

    private fun ResultSet.card(includeModes: Boolean) = CatalogCard(
        cardId = getString("cardId"),
        dbfId = nullableInt("dbfId"),
        name = getString("name").orEmpty(),
        attack = nullableInt("attack"),
        health = nullableInt("health"),
        cost = nullableInt("cost"),
        text = getString("text").orEmpty(),
        type = getString("type"),
        cardSet = getString("cardSet"),
        modes = if (includeModes) readModes() else emptySet(),
    )

    private fun ResultSet.nullableInt(name: String): Int? {
        val number = getInt(name)
        return if (wasNull()) null else number
    }

    companion object {
        internal fun definitions(catalog: () -> CardCatalog) =
            CardDefinitionQuery { JdbcRuleConnection(catalog().open()) }.definitions

        private val modeColumns = ModeEnum.entries.joinToString { "${modeCondition(it)} AS ${it.name}" }

        private fun modeCondition(mode: ModeEnum): String = when (mode) {
            ModeEnum.BATTLEGROUNDS -> """
                (cardSet = '1453' OR type IN ('BATTLEGROUND_HERO_BUDDY', 'BATTLEGROUND_QUEST_REWARD',
                    'BATTLEGROUND_SPELL', 'BATTLEGROUND_ANOMALY', 'BATTLEGROUND_TRINKET')
                    OR (type = 'MINION' AND EXISTS (SELECT 1 FROM card_tags t
                        WHERE t.cardId = cards.cardId AND t.tagId = 1440 AND t.isReference = 0 AND t.value > 0)))
            """.trimIndent()

            ModeEnum.CONSTRUCTED -> """
                (type IN ('MINION', 'SPELL', 'WEAPON', 'HERO', 'LOCATION') AND cost IS NOT NULL
                    AND EXISTS (SELECT 1 FROM card_tags t
                        WHERE t.cardId = cards.cardId AND t.tagId = 321 AND t.isReference = 0 AND t.value = 1))
            """.trimIndent()
        }

        fun default(): CardCatalog = CardCatalog(
            Path.of(System.getProperty("user.dir"), "data", RuleDatabase.DEFAULT_FILE_NAME).toAbsolutePath()
        )
    }
}
