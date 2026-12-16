package club.xiaojiawei.hs.app.catalog

import club.xiaojiawei.hs.extractor.CardInfo
import club.xiaojiawei.hs.extractor.CardInfoExtractor
import club.xiaojiawei.hs.extractor.DatabaseVersionStatusEnum
import club.xiaojiawei.hs.extractor.HearthstoneVersionReader
import club.xiaojiawei.hs.generator.CardCatalogVersion
import club.xiaojiawei.hs.generator.CardCatalogVersion.DATABASE_VERSION
import club.xiaojiawei.hs.generator.JdbcRuleConnection
import com.fasterxml.jackson.databind.ObjectMapper
import org.sqlite.SQLiteConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager

/**
 * 从已安装客户端提取卡牌资料，以单个事务更新本地卡库，不访问网络。
 * @author 肖嘉威
 * @date 2026/10/26
 */
class LocalCardCatalogUpdater(
    private val readClientVersion: (Path) -> String = { HearthstoneVersionReader(it).read() },
    private val extract: (Path) -> Collection<CardInfo> = { gameDirectory ->
        CardInfoExtractor(gameDirectory, "zhCN").index().cards.values
    },
) {
    data class UpdateResult(val database: Path, val cardCount: Int, val updated: Boolean)

    /**
     * 只读校验卡库结构版本和客户端版本。数据库或客户端读取失败时抛出异常。
     */
    fun checkVersion(gameDirectory: Path, database: Path = CardCatalog.default().path): DatabaseVersionStatusEnum =
        checkVersion(database) { readClientVersion(gameDirectory.toAbsolutePath().normalize()) }

    private fun checkVersion(database: Path, clientVersion: () -> String): DatabaseVersionStatusEnum {
        if (Files.notExists(database)) return DatabaseVersionStatusEnum.MISSING
        val config = SQLiteConfig().apply { setReadOnly(true) }
        val stored =
            DriverManager.getConnection("jdbc:sqlite:${database.toAbsolutePath()}", config.toProperties()).use {
                CardCatalogVersion.read(JdbcRuleConnection(it))
            } ?: return DatabaseVersionStatusEnum.INCOMPATIBLE_SCHEMA
        return if (stored.clientVersion == clientVersion()) DatabaseVersionStatusEnum.MATCH
        else DatabaseVersionStatusEnum.CLIENT_VERSION_MISMATCH
    }

    fun update(
        gameDirectory: Path,
        database: Path = CardCatalog.default().path,
        progress: (String) -> Unit = {},
    ): UpdateResult {
        val game = gameDirectory.toAbsolutePath().normalize()
        val output = database.toAbsolutePath().normalize()
        val clientVersion = readClientVersion(game)
        when (checkVersion(output) { clientVersion }) {
            DatabaseVersionStatusEnum.MATCH -> {
                val count = DriverManager.getConnection("jdbc:sqlite:$output").use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT COUNT(*) FROM cards").use { rows -> rows.next(); rows.getInt(1) }
                    }
                }
                return UpdateResult(output, count, false)
            }

            DatabaseVersionStatusEnum.INCOMPATIBLE_SCHEMA -> Files.delete(output)
            DatabaseVersionStatusEnum.MISSING, DatabaseVersionStatusEnum.CLIENT_VERSION_MISMATCH -> Unit
        }
        progress("正在读取本地客户端卡牌资料…")
        val cards = extract(game)
        val cardIds = cards.associate { it.dbfId to it.cardId }
        require(cardIds.size == cards.size) { "客户端卡牌 dbfId 重复" }
        val json = ObjectMapper()
        progress("已提取 ${cards.size} 张卡牌，正在写入数据库…")
        Files.createDirectories(output.parent)
        DriverManager.getConnection("jdbc:sqlite:$output").use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement ->
                    statement.execute(
                        """
                        CREATE TABLE IF NOT EXISTS cards (
                            cardId TEXT PRIMARY KEY, dbfId INTEGER, name TEXT,
                            attack INTEGER, health INTEGER, cost INTEGER,
                            text TEXT, type TEXT, cardSet TEXT, spellSchool INTEGER,
                            races TEXT, relatedCardIds TEXT NOT NULL
                        )
                    """.trimIndent()
                    )
                    statement.executeUpdate("DELETE FROM cards")
                    statement.executeUpdate("CREATE INDEX IF NOT EXISTS cards_name ON cards(name)")
                    statement.execute(
                        """
                        CREATE TABLE IF NOT EXISTS card_tags (
                            cardId TEXT NOT NULL, tagId INTEGER NOT NULL, value INTEGER NOT NULL,
                            isReference INTEGER NOT NULL, isKeyword INTEGER NOT NULL,
                            PRIMARY KEY(cardId, tagId)
                        )
                        """.trimIndent()
                    )
                    statement.executeUpdate("DELETE FROM card_tags")
                }
                connection.prepareStatement(
                    "INSERT INTO cards(cardId,dbfId,name,attack,health,cost,text,type,cardSet,spellSchool,races,relatedCardIds) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)"
                ).use { statement ->
                    for (card in cards) {
                        val related = (listOfNotNull(card.tags[1452], card.tags[4314]) + card.relatedCardDbfIds)
                            .filter { it > 0 }.map(cardIds::getValue).distinct()
                        val races = if (card.races.any { it.race == null }) null
                        else json.writeValueAsString(card.races.map { it.race }.distinct())
                        listOf(
                            card.cardId, card.dbfId, card.name, card.attack, card.health, card.cost,
                            card.text, card.cardType, card.cardSetId?.toString(),
                            (card.tags[1635] ?: 0).takeUnless { 1635 in card.referenceTags }, races,
                            json.writeValueAsString(related)
                        ).forEachIndexed { index, value ->
                            statement.setObject(index + 1, value)
                        }
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
                connection.prepareStatement(
                    "INSERT INTO card_tags(cardId,tagId,value,isReference,isKeyword) VALUES(?,?,?,?,?)"
                ).use { statement ->
                    for (card in cards) for ((tag, value) in card.tags) {
                        statement.setString(1, card.cardId)
                        statement.setInt(2, tag)
                        statement.setInt(3, value)
                        statement.setInt(4, if (tag in card.referenceTags) 1 else 0)
                        statement.setInt(5, if (tag in card.keywordTags) 1 else 0)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
                connection.createStatement().use { statement ->
                    statement.execute(
                        "CREATE TABLE IF NOT EXISTS card_catalog_version (database_version INTEGER NOT NULL, client_version TEXT NOT NULL)"
                    )
                    statement.executeUpdate("DELETE FROM card_catalog_version")
                }
                connection.prepareStatement("INSERT INTO card_catalog_version(database_version, client_version) VALUES(?, ?)")
                    .use { statement ->
                        statement.setInt(1, DATABASE_VERSION)
                        statement.setString(2, clientVersion)
                        statement.executeUpdate()
                    }
                connection.commit()
            } catch (failure: Throwable) {
                try {
                    connection.rollback()
                } catch (rollbackFailure: Throwable) {
                    failure.addSuppressed(rollbackFailure)
                }
                throw failure
            }
        }
        return UpdateResult(output, cards.size, true)
    }
}
