package club.xiaojiawei.hs.app.listener

import club.xiaojiawei.hs.app.statistics.DesktopStatistics
import club.xiaojiawei.hs.app.status.GameStatisticsState
import club.xiaojiawei.hs.runtime.statistics.estimatedExperience
import club.xiaojiawei.hs.host.statistics.StatisticsRecord
import club.xiaojiawei.hs.host.statistics.StatisticsStrategy

/** Persist only games whose live start and end were observed by the new core. */
object StatisticsListener {
    val launch: Unit by lazy {
        GameStatisticsState.addCompletedListener { game ->
            val strategy = game.plan?.let { StatisticsStrategy(it.strategy.key, it.strategy.displayName, it.mode) }
            val experience = game.estimatedExperience(strategy?.mode)
            DesktopStatistics.store.save(StatisticsRecord.from(game, strategy, experience, "windows"))
        }
    }
}
