package club.xiaojiawei.hs.extractor

import org.sqlite.SQLiteConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import kotlin.collections.iterator

/**
 * 单个资源包的文件指纹及解析结果，资源包路径相对于 Data/Win。
 * @author 肖嘉威
 * @date 2026/10/26
 */
internal data class IndexedResourceBundle(
    val path: String,
    val size: Long,
    val modifiedTime: String,
    val definitions: Map<String, String> = emptyMap(),
    val textures: List<TextureInfo> = emptyList(),
)

/**
 * 一次完整扫描的客户端标识和资源包快照。
 * @author 肖嘉威
 * @date 2026/10/26
 */
internal data class StoredCardArtIndex(
    val gameDirectory: String,
    val locale: String,
    val gameVersion: String,
    val bundles: List<IndexedResourceBundle>,
)

/**
 * 原画索引的 SQLite 持久化；写入失败回滚整份快照，读取错误交由调用方处理。
 * @author 肖嘉威
 * @date 2026/10/26
 */
internal class CardArtIndexStore(private val database: Path) {
    fun checkVersion(gameDirectory: Path): DatabaseVersionStatusEnum {
        if (Files.notExists(database)) return DatabaseVersionStatusEnum.MISSING
        val config = SQLiteConfig().apply { setReadOnly(true) }
        val metadata =
            DriverManager.getConnection("jdbc:sqlite:${database.toAbsolutePath()}", config.toProperties()).use {
                it.autoCommit = false
                readMetadata(it)
            } ?: return DatabaseVersionStatusEnum.INCOMPATIBLE_SCHEMA
        return if (metadata.gameVersion == HearthstoneVersionReader(gameDirectory).read()) DatabaseVersionStatusEnum.MATCH
        else DatabaseVersionStatusEnum.CLIENT_VERSION_MISMATCH
    }

    private fun readMetadata(connection: Connection): StoredCardArtIndex? {
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT schema_version FROM metadata").use { rows ->
                check(rows.next()) { "原画索引缺少元数据：$database" }
                if (rows.getInt("schema_version") != SCHEMA_VERSION) return null
            }
            return statement.executeQuery("SELECT root, locale, fullgameversion FROM metadata").use { rows ->
                check(rows.next()) { "原画索引缺少元数据：$database" }
                StoredCardArtIndex(
                    rows.getString("root"),
                    rows.getString("locale"),
                    rows.getString("fullgameversion"),
                    emptyList()
                )
            }
        }
    }

    private fun ResultSet.texture() = TextureInfo(
        getString("guid"), getString("name"), getString("bundle"), getString("asset_file"),
        getLong("path_id"), getInt("width"), getInt("height"), getInt("format"),
    )

    fun findTexture(cardId: String): TextureInfo? {
        // 与全量匹配保持一致：后写入的定义优先，主纹理包优先，同尺寸保留先写入的纹理。
        val sql = """
            SELECT * FROM textures
            WHERE guid = (SELECT guid FROM card_definitions WHERE card_id = ? ORDER BY rowid DESC LIMIT 1)
            ORDER BY (lower(bundle) GLOB 'cardtexture*-texture-*.unity3d') DESC, width * height DESC, rowid
            LIMIT 1
        """.trimIndent()
        val config = SQLiteConfig().apply { setReadOnly(true) }
        return DriverManager.getConnection("jdbc:sqlite:${database.toAbsolutePath()}", config.toProperties())
            .use { connection ->
                connection.prepareStatement(sql).use { statement ->
                    statement.setString(1, cardId)
                    statement.executeQuery().use { rows -> if (rows.next()) rows.texture() else null }
                }
            }
    }

    fun load(): StoredCardArtIndex? {
        if (!Files.exists(database)) return null
        return connect().use { connection ->
            connection.autoCommit = false
            val metadata = readMetadata(connection) ?: return null
            val definitions = linkedMapOf<String, MutableMap<String, String>>()
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT bundle, card_id, guid FROM card_definitions ORDER BY rowid").use { rows ->
                    while (rows.next()) {
                        definitions.getOrPut(rows.getString("bundle")) { linkedMapOf() }[rows.getString("card_id")] =
                            rows.getString("guid")
                    }
                }
            }
            val textures = linkedMapOf<String, MutableList<TextureInfo>>()
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT bundle, asset_file, path_id, guid, name, width, height, format FROM textures ORDER BY rowid").use { rows ->
                    while (rows.next()) {
                        val bundle = rows.getString("bundle")
                        textures.getOrPut(bundle) { mutableListOf() } += rows.texture()
                    }
                }
            }
            val bundles = connection.createStatement().use { statement ->
                statement.executeQuery("SELECT path, size, mtime FROM resource_bundles ORDER BY rowid").use { rows ->
                    buildList {
                        while (rows.next()) {
                            val path = rows.getString("path")
                            add(IndexedResourceBundle(path, rows.getLong("size"), rows.getString("mtime"),
                                definitions[path].orEmpty(), textures[path].orEmpty()))
                        }
                    }
                }
            }
            metadata.copy(bundles = bundles)
        }
    }

    fun save(index: StoredCardArtIndex) {
        Files.createDirectories(database.toAbsolutePath().parent)
        connect().use { connection ->
            connection.createStatement().use { it.execute("PRAGMA foreign_keys=ON") }
            connection.autoCommit = false
            try {
                dropIncompatibleSchema(connection)
                createTables(connection)
                connection.createStatement().use { statement ->
                    statement.executeUpdate("DELETE FROM textures")
                    statement.executeUpdate("DELETE FROM card_definitions")
                    statement.executeUpdate("DELETE FROM resource_bundles")
                    statement.executeUpdate("DELETE FROM metadata")
                }
                connection.prepareStatement("INSERT INTO metadata(schema_version,root,locale,fullgameversion) VALUES(?,?,?,?)").use {
                    it.setInt(1, SCHEMA_VERSION)
                    it.setString(2, index.gameDirectory)
                    it.setString(3, index.locale)
                    it.setString(4, index.gameVersion)
                    it.executeUpdate()
                }
                connection.prepareStatement("INSERT INTO resource_bundles(path,size,mtime) VALUES(?,?,?)").use { bundles ->
                    connection.prepareStatement("INSERT INTO card_definitions(bundle,card_id,guid) VALUES(?,?,?)").use { definitions ->
                        connection.prepareStatement("INSERT INTO textures(bundle,asset_file,path_id,guid,name,width,height,format) VALUES(?,?,?,?,?,?,?,?)").use { textures ->
                            for (bundle in index.bundles) {
                                bundles.setString(1, bundle.path)
                                bundles.setLong(2, bundle.size)
                                bundles.setString(3, bundle.modifiedTime)
                                bundles.addBatch()
                                for ((cardId, guid) in bundle.definitions) {
                                    definitions.setString(1, bundle.path)
                                    definitions.setString(2, cardId)
                                    definitions.setString(3, guid)
                                    definitions.addBatch()
                                }
                                for (texture in bundle.textures) {
                                    textures.setString(1, bundle.path)
                                    textures.setString(2, texture.assetFile)
                                    textures.setLong(3, texture.pathId)
                                    textures.setString(4, texture.guid)
                                    textures.setString(5, texture.name)
                                    textures.setInt(6, texture.width)
                                    textures.setInt(7, texture.height)
                                    textures.setInt(8, texture.format)
                                    textures.addBatch()
                                }
                            }
                            bundles.executeBatch()
                            definitions.executeBatch()
                            textures.executeBatch()
                        }
                    }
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
    }

    private fun connect(): Connection = DriverManager.getConnection("jdbc:sqlite:${database.toAbsolutePath()}")

    /** 模式版本不同时在保存事务中重建表结构；失败时旧结构和旧数据一起回滚。 */
    private fun dropIncompatibleSchema(connection: Connection) {
        connection.createStatement().use { statement ->
            val hasMetadata = statement.executeQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='metadata'"
            ).use { it.next() }
            if (!hasMetadata) return
            val version = statement.executeQuery("SELECT schema_version FROM metadata").use { rows ->
                check(rows.next()) { "原画索引缺少元数据：$database" }
                rows.getInt("schema_version")
            }
            if (version == SCHEMA_VERSION) return
            statement.executeUpdate("DROP TABLE IF EXISTS textures")
            statement.executeUpdate("DROP TABLE IF EXISTS card_definitions")
            statement.executeUpdate("DROP TABLE IF EXISTS resource_bundles")
            statement.executeUpdate("DROP TABLE metadata")
        }
    }

    private fun createTables(connection: Connection) {
        connection.createStatement().use { statement ->
            statement.execute("""
                CREATE TABLE IF NOT EXISTS metadata (
                    schema_version INTEGER NOT NULL, root TEXT NOT NULL,
                    locale TEXT NOT NULL, fullgameversion TEXT NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS resource_bundles (
                    path TEXT PRIMARY KEY, size INTEGER NOT NULL, mtime TEXT NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS card_definitions (
                    bundle TEXT NOT NULL REFERENCES resource_bundles(path),
                    card_id TEXT NOT NULL, guid TEXT NOT NULL,
                    PRIMARY KEY(bundle, card_id)
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS textures (
                    bundle TEXT NOT NULL REFERENCES resource_bundles(path), asset_file TEXT NOT NULL,
                    path_id INTEGER NOT NULL, guid TEXT NOT NULL, name TEXT NOT NULL,
                    width INTEGER NOT NULL, height INTEGER NOT NULL, format INTEGER NOT NULL,
                    PRIMARY KEY(bundle, asset_file, path_id)
                )
            """.trimIndent())
            statement.execute("CREATE INDEX IF NOT EXISTS card_definitions_card_id ON card_definitions(card_id)")
            statement.execute("CREATE INDEX IF NOT EXISTS textures_guid ON textures(guid)")
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
    }
}
