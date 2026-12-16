package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.core.ChannelSource
import java.util.concurrent.TimeUnit

/**
 * 按 Power 日志的写入位置计时，读取积压数据不会延长空闲期限。
 * @author 肖嘉威
 * @date 2026/12/16 09:15
 */
class PowerLogIdleMonitor(private val nanoTime: () -> Long = System::nanoTime) {
    companion object {
        const val DEFAULT_MINUTES = 10
        const val CHECK_INTERVAL_MINUTES = 1L
    }

    private var source: ChannelSource.Identity? = null
    private var written = 0L
    private var lastActivity = nanoTime()
    private var lastCheck = lastActivity

    @Synchronized
    fun reset() {
        lastActivity = nanoTime()
        lastCheck = lastActivity
        source = null
    }

    @Synchronized
    internal fun observe(identity: ChannelSource.Identity, position: Long) {
        if (identity == source && position > written) lastActivity = nanoTime()
        source = identity
        written = position
    }

    @Synchronized
    fun expiredMinutes(configuredMinutes: () -> Long): Long? {
        val now = nanoTime()
        if (now - lastCheck < TimeUnit.MINUTES.toNanos(CHECK_INTERVAL_MINUTES)) return null
        lastCheck = now
        val minutes = configuredMinutes()
        return minutes.takeIf { now - lastActivity > TimeUnit.MINUTES.toNanos(it) }
    }
}
