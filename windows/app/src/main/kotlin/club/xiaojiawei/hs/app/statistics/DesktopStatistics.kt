package club.xiaojiawei.hs.app.statistics

import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.host.statistics.STATISTICS_DB_NAME
import club.xiaojiawei.hs.host.statistics.StatisticsStore
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/**
 * 通过 JDBC 接入共享对局统计库。
 * @author 肖嘉威
 * @date 2026/11/27 14:34
 */
internal object DesktopStatistics {
    val store by lazy { open(DATA_DIR.resolve(STATISTICS_DB_NAME)) }

    fun open(path: Path): StatisticsStore {
        Files.createDirectories(path.toAbsolutePath().parent)
        return StatisticsStore(object : StatisticsStore.Database {
            override fun <T> access(action: (StatisticsStore.Connection) -> T): T =
                DriverManager.getConnection("jdbc:sqlite:$path").use { action(JdbcConnection(it)) }
        })
    }

    private class JdbcConnection(private val connection: Connection) : StatisticsStore.Connection {
        override fun transaction(action: () -> Unit) {
            connection.autoCommit = false
            try {
                action()
                connection.commit()
            } catch (failure: Throwable) {
                try {
                    connection.rollback()
                } catch (rollbackFailure: Exception) {
                    failure.addSuppressed(rollbackFailure)
                }
                throw failure
            }
        }

        override fun execute(sql: String, arguments: List<Any?>): Int =
            connection.prepareStatement(sql).use { statement ->
                statement.bind(arguments)
                statement.executeUpdate()
            }

        override fun <T> query(sql: String, arguments: List<String>, read: (StatisticsStore.Row) -> T): List<T> =
            connection.prepareStatement(sql).use { statement ->
                statement.bind(arguments)
                statement.executeQuery().use { rows ->
                    val row = JdbcRow(rows)
                    buildList { while (rows.next()) add(read(row)) }
                }
            }

        private fun PreparedStatement.bind(arguments: List<Any?>) {
            arguments.forEachIndexed { index, value -> setObject(index + 1, value) }
        }
    }

    private class JdbcRow(private val rows: ResultSet) : StatisticsStore.Row {
        override fun text(index: Int): String? = rows.getString(index + 1)
        override fun number(index: Int): Long = rows.getLong(index + 1)
    }
}
