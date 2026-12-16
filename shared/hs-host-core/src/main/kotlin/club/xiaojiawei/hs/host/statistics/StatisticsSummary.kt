package club.xiaojiawei.hs.host.statistics

import club.xiaojiawei.hs.core.ObservedGameTracker.OutcomeEnum
import java.time.Duration

/**
 * 汇总已观测的对局结果、经验和时长。
 * @author 肖嘉威
 * @date 2026/11/27 12:30
 */
data class StatisticsSummary(
    val games: Long = 0,
    val wins: Long = 0,
    val losses: Long = 0,
    val ties: Long = 0,
    val unknown: Long = 0,
    val experience: Long = 0,
    val observedTime: Duration = Duration.ZERO,
) {
    val winRate: Double?
        get() = (wins + losses).takeIf { it > 0 }?.let { wins.toDouble() / it }

    fun withRecord(record: StatisticsRecord): StatisticsSummary =
        withGame(record.outcome, Duration.ofMillis(record.observedDurationMs), record.experience)

    fun withGame(outcome: OutcomeEnum, observedDuration: Duration, experience: Int): StatisticsSummary = copy(
        games = games + 1,
        wins = wins + if (outcome == OutcomeEnum.WON) 1 else 0,
        losses = losses + if (outcome == OutcomeEnum.LOST) 1 else 0,
        ties = ties + if (outcome == OutcomeEnum.TIED) 1 else 0,
        unknown = unknown + if (outcome == OutcomeEnum.UNKNOWN) 1 else 0,
        experience = this.experience + experience,
        observedTime = observedTime.plus(observedDuration),
    )
}
