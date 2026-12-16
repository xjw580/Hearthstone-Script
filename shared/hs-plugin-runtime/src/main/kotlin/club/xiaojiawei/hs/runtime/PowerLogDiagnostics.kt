package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.MemoryPowerLogReader.Companion.CHANNEL_HISTORY_MISSING
import club.xiaojiawei.hs.core.PowerLogSourceDiagnostic
import org.slf4j.LoggerFactory

/**
 * 发布 Power 日志的状态和来源诊断。
 * @author 肖嘉威
 * @date 2026/12/2 01:32
 */
object PowerLogDiagnostics {
    private val log = LoggerFactory.getLogger(PowerLogDiagnostics::class.java)

    internal fun gameRestored() {
        log.info("当前对局重建成功")
    }

    fun report(
        frame: GameLogSession.Frame, diagnostics: List<PowerLogSourceDiagnostic>, source: String, inCurrentGame: Boolean,
    ) {
        for (diagnostic in frame.stateDiagnostics) {
            if (diagnostic.code != CHANNEL_HISTORY_MISSING) {
                log.error("游戏状态诊断 [{}] {}: {}", source, diagnostic.code, diagnostic.message)
            }
        }
        for (diagnostic in diagnostics) {
            if (diagnostic.code == CHANNEL_HISTORY_MISSING) {
                if (inCurrentGame) log.info("日志不完整，正在重建当前对局")
            } else {
                log.debug("游戏日志来源诊断 [{}] {}: {}", source, diagnostic.code, diagnostic.message)
            }
        }
    }
}
