package club.xiaojiawei.hs.app.statistics

import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.Duration
import club.xiaojiawei.hs.runtime.statistics.calculateExperience as estimateExperience

/**
 * 按对局模式、胜负和时长预估经验。
 * @author 肖嘉威
 * @date 2026/11/11 15:44
 */
fun calculateExperience(mode: RunModeEnum?, isWin: Boolean, duration: Duration): Int =
    estimateExperience(mode, isWin, duration)
