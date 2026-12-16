package club.xiaojiawei.hs.generator

import java.sql.Connection

/**
 * 通过 JDBC 读取卡库资料，关闭时释放调用方提供的连接。
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class JdbcRuleConnection(private val connection: Connection) : RuleDatabase.Connection {
    override fun <T> query(sql: String, arguments: Collection<String>, read: (RuleDatabase.Rows) -> T): T =
        connection.prepareStatement(sql).use { statement ->
            arguments.forEachIndexed { index, value -> statement.setString(index + 1, value) }
            statement.executeQuery().use { rows ->
                read(object : RuleDatabase.Rows {
                    override fun next(): Boolean = rows.next()
                    override fun getString(column: String): String? = rows.getString(column)
                })
            }
        }

    override fun close() = connection.close()
}
