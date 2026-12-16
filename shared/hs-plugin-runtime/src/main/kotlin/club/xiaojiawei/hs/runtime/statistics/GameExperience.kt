package club.xiaojiawei.hs.runtime.statistics

import club.xiaojiawei.hs.core.ObservedGameTracker.Completed
import club.xiaojiawei.hs.core.ObservedGameTracker.OutcomeEnum
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.Duration

/**
 * 按对局模式、胜负和时长预估经验。
 * @author 肖嘉威
 * @date 2026/11/26 12:43
 */
fun calculateExperience(mode: RunModeEnum?, isWin: Boolean, duration: Duration): Int {
    val rate = when (mode) {
        RunModeEnum.STANDARD, RunModeEnum.WILD, RunModeEnum.CLASSIC, RunModeEnum.TWIST -> if (isWin) 8 else 6
        RunModeEnum.CASUAL, RunModeEnum.BACON -> if (isWin) 6 else 4
        RunModeEnum.PRACTICE, RunModeEnum.FRIENDLY, null -> 0
    }
    return duration.toMinutes().coerceAtMost(30).toInt() * rate
}

fun Completed<*>.estimatedExperience(mode: RunModeEnum?): Int =
    calculateExperience(mode, outcome == OutcomeEnum.WON, observedDuration)
