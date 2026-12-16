package club.xiaojiawei.hs.app.service

import java.util.concurrent.TimeUnit

/**
 * 自动恢复间隔与稳定运行后的计数复位
 * @author 肖嘉威
 * @date 2026/11/19 21:26
 */
internal class RecoveryBackoff(private val nanoTime: () -> Long = System::nanoTime) {
    private var failures = 0
    private var healthySince: Long? = null

    @Synchronized
    fun failed(): Long {
        if (healthySince?.let { nanoTime() - it >= TimeUnit.MINUTES.toNanos(2) } == true) reset()
        healthySince = null
        val delay = minOf(60L, 10L shl failures.coerceAtMost(3))
        failures = (failures + 1).coerceAtMost(3)
        return delay
    }

    @Synchronized
    fun ready() {
        if (healthySince == null) healthySince = nanoTime()
    }

    @Synchronized
    fun reset() {
        failures = 0
        healthySince = null
    }
}
