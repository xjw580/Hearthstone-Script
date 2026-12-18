package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.plugin.StrategyRunPlan
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.core.ObservedGameTracker.Completed
import club.xiaojiawei.hs.core.ObservedGameTracker.OutcomeEnum
import club.xiaojiawei.hs.core.ObservedGameTracker.Update
import club.xiaojiawei.hs.host.statistics.StatisticsSummary
import club.xiaojiawei.hs.runtime.SurrenderStatistics
import club.xiaojiawei.hs.runtime.statistics.estimatedExperience
import club.xiaojiawei.hs.sdk.RunModeEnum
import javafx.beans.property.ReadOnlyObjectWrapper
import java.util.concurrent.CopyOnWriteArrayList

/** JavaFX publishes immutable totals; completion consumers run on the observation scheduler. */
object GameStatisticsState {
    data class Totals(
        val summary: StatisticsSummary = StatisticsSummary(),
        val winStreak: Int = 0,
        val surrender: SurrenderStatistics = SurrenderStatistics(),
    )

    private val published = ReadOnlyObjectWrapper(Totals())
    val totalsProperty = published.readOnlyProperty

    @Volatile
    var totals = Totals()
        private set

    @Volatile
    var inGame = false
        private set
    private val completedListeners = CopyOnWriteArrayList<(Completed<StrategyRunPlan>) -> Unit>()

    fun accept(update: Update<StrategyRunPlan>, stillCurrent: () -> Boolean = { true }) {
        val game = synchronized(this) {
            if (!stillCurrent()) return
            inGame = update.inGame
            val completed = update.completed ?: return
            val old = totals
            val won = completed.outcome == OutcomeEnum.WON
            val experience = completed.estimatedExperience(completed.plan?.mode)
            totals = Totals(
                summary = old.summary.withGame(completed.outcome, completed.observedDuration, experience),
                winStreak = if (won) old.winStreak + 1 else 0,
                surrender = if (completed.plan?.mode == RunModeEnum.BACON) old.surrender else old.surrender.completed(
                    won
                ),
            )
            completed
        }
        runUI { published.set(totals) }
        completedListeners.forEach { listener ->
            try {
                listener(game)
            } catch (failure: Exception) {
                log.warn(failure) { "处理对局结束通知失败" }
            }
        }
    }

    fun addCompletedListener(listener: (Completed<StrategyRunPlan>) -> Unit) {
        completedListeners.add(listener)
    }

    @Synchronized
    fun resetStatistics() {
        totals = Totals()
        runUI { published.set(totals) }
    }
}
