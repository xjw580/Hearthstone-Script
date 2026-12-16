package club.xiaojiawei.hs.host.statistics

import club.xiaojiawei.hs.core.ObservedGameTracker.Completed
import club.xiaojiawei.hs.core.ObservedGameTracker.OutcomeEnum
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 保存和查询两端共用的对局统计。
 * @author 肖嘉威
 * @date 2026/11/27 14:33
 */
class StatisticsStore(private val database: Database) {
    interface Database {
        fun <T> access(action: (Connection) -> T): T
    }

    interface Connection {
        fun transaction(action: () -> Unit)
        fun execute(sql: String, arguments: List<Any?> = emptyList()): Int
        fun <T> query(sql: String, arguments: List<String> = emptyList(), read: (Row) -> T): List<T>
    }

    interface Row {
        fun text(index: Int): String?
        fun number(index: Int): Long
    }

    init {
        database.access { connection ->
            connection.transaction {
                val columns = connection.query("PRAGMA table_info(records)") { it.text(1) }
                val migrateLegacyKey = "id" !in columns && columns.containsAll(LEGACY_KEY_COLUMNS)
                if (migrateLegacyKey) connection.execute("ALTER TABLE records RENAME TO records_before_id")
                connection.execute(
                    """
                    CREATE TABLE IF NOT EXISTS records (
                        id TEXT NOT NULL PRIMARY KEY,
                        strategy_id TEXT,
                        strategy_name TEXT,
                        run_mode TEXT,
                        outcome TEXT NOT NULL CHECK (outcome IN ('WON', 'LOST', 'TIED', 'UNKNOWN')),
                        observed_start INTEGER NOT NULL,
                        observed_end INTEGER NOT NULL,
                        observed_duration_ms INTEGER NOT NULL CHECK (observed_duration_ms >= 0),
                        experience INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                if (migrateLegacyKey) {
                    connection.execute(
                        """
                        INSERT INTO records (
                            id, strategy_id, strategy_name, run_mode, outcome,
                            observed_start, observed_end, observed_duration_ms, experience
                        )
                        SELECT 'legacy:' || session_id || ':' || epoch, strategy_id, strategy_name, run_mode,
                               outcome, observed_start, observed_end, observed_duration_ms, experience
                        FROM records_before_id
                        """.trimIndent(),
                    )
                    connection.execute("DROP TABLE records_before_id")
                }
                connection.execute("CREATE INDEX IF NOT EXISTS records_observed_end ON records(observed_end)")
            }
        }
    }

    fun save(record: StatisticsRecord): Boolean = database.access { connection ->
        connection.execute(
            """
            INSERT INTO records (
                id, strategy_id, strategy_name, run_mode, outcome,
                observed_start, observed_end, observed_duration_ms, experience
            )
            SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?
            WHERE NOT EXISTS (SELECT 1 FROM records WHERE id = ?)
            """.trimIndent(),
            listOf(
                record.id, record.strategy?.id, record.strategy?.name,
                record.strategy?.mode?.name, record.outcome.name, record.observedStart.toEpochMilli(),
                record.observedEnd.toEpochMilli(), record.observedDurationMs, record.experience,
                record.id,
            ),
        ) == 1
    }

    fun report(filter: StatisticsFilter): StatisticsReport = StatisticsReport(
        records(
            filter.from?.atStartOfDay(STATISTICS_ZONE)?.toInstant(),
            filter.through?.plusDays(1)?.atStartOfDay(STATISTICS_ZONE)?.toInstant(),
            filter.mode,
            filter.strategyId,
        ),
    )

    fun records(
        from: Instant?,
        until: Instant?,
        mode: RunModeEnum? = null,
        strategyId: String? = null,
    ): List<StatisticsRecord> {
        val conditions = mutableListOf<String>()
        val arguments = mutableListOf<String>()
        from?.let {
            conditions += "observed_end >= ?"
            arguments += it.toEpochMilli().toString()
        }
        until?.let {
            conditions += "observed_end < ?"
            arguments += it.toEpochMilli().toString()
        }
        mode?.let {
            conditions += "run_mode = ?"
            arguments += it.name
        }
        strategyId?.let {
            conditions += "strategy_id = ?"
            arguments += it
        }
        val where = if (conditions.isEmpty()) "" else conditions.joinToString(" AND ", prefix = " WHERE ")
        return database.access { connection ->
            connection.query(
                """
                SELECT id, strategy_id, strategy_name, run_mode, outcome,
                       observed_start, observed_end, observed_duration_ms, experience
                FROM records
                """.trimIndent() + where + " ORDER BY observed_end DESC, id DESC",
                arguments,
            ) { row ->
                val strategy = row.text(1)?.let { id ->
                    StatisticsStrategy(id, checkNotNull(row.text(2)), RunModeEnum.valueOf(checkNotNull(row.text(3))))
                }
                StatisticsRecord(
                    checkNotNull(row.text(0)), strategy, OutcomeEnum.valueOf(checkNotNull(row.text(4))),
                    Instant.ofEpochMilli(row.number(5)), Instant.ofEpochMilli(row.number(6)), row.number(7),
                    row.number(8).toInt(),
                )
            }
        }
    }

    private companion object {
        val LEGACY_KEY_COLUMNS = setOf(
            "session_id", "epoch", "strategy_id", "strategy_name", "run_mode", "outcome",
            "observed_start", "observed_end", "observed_duration_ms", "experience",
        )
    }

}

const val STATISTICS_DB_NAME = "statistics.db"
val STATISTICS_ZONE: ZoneOffset = ZoneOffset.ofHours(8)

data class StatisticsStrategy(val id: String, val name: String, val mode: RunModeEnum)

data class StatisticsRecord(
    val id: String,
    val strategy: StatisticsStrategy?,
    val outcome: OutcomeEnum,
    val observedStart: Instant,
    val observedEnd: Instant,
    val observedDurationMs: Long,
    val experience: Int,
) {
    companion object {
        fun from(game: Completed<*>, strategy: StatisticsStrategy?, experience: Int, idPrefix: String) =
            StatisticsRecord(
                "$idPrefix-${game.key.sessionId}-${game.key.epoch}", strategy, game.outcome, game.observedStart,
                game.observedEnd, game.observedDuration.toMillis(), experience,
            )
    }
}

data class StatisticsFilter(
    val from: LocalDate? = null,
    val through: LocalDate? = null,
    val mode: RunModeEnum? = null,
    val strategyId: String? = null,
) {
    init {
        require(from == null || through == null || from <= through) { "结束日期不能早于开始日期" }
    }
}

class StatisticsReport(val records: List<StatisticsRecord>) {
    val summary = records.fold(StatisticsSummary(), StatisticsSummary::withRecord)
    val byDay by lazy { records.groupBy { it.observedEnd.atOffset(STATISTICS_ZONE).toLocalDate() } }
    val modeCounts by lazy { records.groupingBy { it.strategy?.mode }.eachCount() }
    val byStrategy by lazy { records.groupBy { it.strategy?.id } }
    val strategies get() = byStrategy.values.mapNotNull { it.first().strategy }
    val hourlyCounts get() = records.groupingBy { it.observedEnd.atOffset(STATISTICS_ZONE).hour }.eachCount()
    val durationCounts get() = records.groupingBy { Duration.ofMillis(it.observedDurationMs).toMinutes() }.eachCount()
    val strategyWinRates
        get() = byStrategy.values.mapNotNull { games ->
            games.fold(StatisticsSummary(), StatisticsSummary::withRecord).winRate?.let { games.first().strategy to it }
        }

    fun forStrategy(id: String?) = if (id == null) this else StatisticsReport(byStrategy[id].orEmpty())
}
