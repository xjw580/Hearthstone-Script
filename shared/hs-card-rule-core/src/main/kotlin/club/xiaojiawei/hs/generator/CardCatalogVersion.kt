package club.xiaojiawei.hs.generator

import java.io.IOException

/**
 * 卡库结构版本与炉石客户端版本。
 * @author 肖嘉威
 * @date 2026/12/11 19:55
 */
object CardCatalogVersion {
    const val DATABASE_VERSION = 1

    data class Metadata(val clientVersion: String?)

    fun read(connection: RuleDatabase.Connection): Metadata? {
        val columns = connection.query("PRAGMA table_info(card_catalog_version)") { rows ->
            buildSet {
                while (rows.next()) rows.getString("name")?.let { add(it) }
            }
        }
        if ("database_version" !in columns || "client_version" !in columns) return null
        return connection.query(
            """
            SELECT database_version, typeof(database_version) AS version_type, client_version
            FROM card_catalog_version
            """.trimIndent(),
        ) { rows ->
            if (!rows.next() || rows.getString("version_type") != "integer" ||
                rows.getString("database_version") != DATABASE_VERSION.toString()
            ) return@query null
            val metadata = Metadata(rows.getString("client_version"))
            metadata.takeUnless { rows.next() }
        }
    }

    fun requireCompatible(connection: RuleDatabase.Connection): Metadata =
        read(connection) ?: throw IOException("卡库结构版本不兼容，需要版本 $DATABASE_VERSION")

    fun compareClientVersions(left: String?, right: String?): Int? {
        val a = parse(left) ?: return null
        val b = parse(right) ?: return null
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { "0" }
            val y = b.getOrElse(i) { "0" }
            val length = x.length.compareTo(y.length)
            if (length != 0) return length
            val value = x.compareTo(y)
            if (value != 0) return value
        }
        return 0
    }

    fun isClientVersionValid(version: String?): Boolean = parse(version) != null

    private val versionPattern = Regex("[0-9]+(?:\\.[0-9]+)+")
    private fun parse(version: String?): List<String>? =
        version?.takeIf(versionPattern::matches)?.split('.')?.map { it.trimStart('0').ifEmpty { "0" } }
}
