package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.enums.ConfigEnum.*
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.runtime.SurrenderSettings

/**
 * 将桌面策略配置发布为对局线程可读取的不可变快照。
 * @author 肖嘉威
 * @date 2026/12/18 16:12
 */
object DesktopSurrenderSettings {
    @Volatile
    var current = read()
        private set

    fun reload() {
        current = read()
    }

    private fun read() = SurrenderSettings(
        turnLimit = ConfigUtil.getString(OVER_TURN_SURRENDER).toInt(),
        lethal = ConfigUtil.getString(KILLED_SURRENDER).toBooleanStrict(),
        timeoutSeconds = ConfigUtil.getString(WAR_TIMEOUT_SURRENDER).toInt(),
        winRateLimit = ConfigUtil.getString(MAXIMUM_WIN_RATE_LIMIT).toInt(),
        winStreakLimit = ConfigUtil.getString(MAXIMUM_WIN_STREAK_LIMIT).toInt(),
    )
}
