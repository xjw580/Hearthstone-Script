package club.xiaojiawei.hs.automation

import org.slf4j.LoggerFactory

/**
 * 判断下一局开始前是否需要为磁盘日志腾出容量。
 * @author 肖嘉威
 * @date 2026/11/28 22:57
 */
object DiskLogReserve {
    private const val RESERVED_BYTES = 4L * 1024 * 1024

    fun requiresRestart(limitBytes: Long, currentBytes: Long): Boolean =
        limitBytes > 0 && currentBytes >= limitBytes - RESERVED_BYTES

    fun restartBeforeNextGame(fileName: String, restart: () -> Unit) {
        LoggerFactory.getLogger(DiskLogReserve::class.java).info("{} 接近配置容量上限，准备重启游戏", fileName)
        restart()
    }

    fun restartExhausted(source: String, restart: () -> Unit) {
        LoggerFactory.getLogger(DiskLogReserve::class.java).warn("{} 已停止写入，停止旧对局观测并准备恢复", source)
        restart()
    }
}
