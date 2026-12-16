package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.consts.GAME_WAR_LOG_NAME
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.DiskLogReserve
import java.nio.file.Path

/**
 * 磁盘日志容量检查与写满恢复；内存日志不使用文件容量策略。
 */
object GameLogCapacity {
    internal val disk = DiskLogCapacity()

    fun allowNextGame(): Boolean {
        if (ScriptStatus.gameLogMode != GameLogModeEnum.DISK || ScriptStatus.maxLogSizeB <= 0) return true
        val file = GameUtil.getLatestLogDir()?.resolve(GAME_WAR_LOG_NAME)
        if (file != null && disk.exhausted(file.toPath())) return false
        val size = file?.takeIf { it.isFile }?.length() ?: 0
        if (!DiskLogReserve.requiresRestart(ScriptStatus.maxLogSizeB.toLong(), size)) return true
        DiskLogReserve.restartBeforeNextGame(GAME_WAR_LOG_NAME) { Core.restart() }
        return false
    }
}

/**
 * 记录已停止写入的磁盘日志来源，读取器重建不能恢复该来源。
 * @author 肖嘉威
 * @date 2026/10/30 00:47
 */
class DiskLogCapacity {
    private val fullSources = mutableSetOf<Path>()
    @Synchronized
    fun markExhausted(path: Path) {
        fullSources.add(path.toAbsolutePath().normalize())
    }

    @Synchronized
    fun exhausted(path: Path): Boolean = path.toAbsolutePath().normalize() in fullSources
}
