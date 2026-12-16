package club.xiaojiawei.hs.host.logging

/**
 * 记录内存日志通道连续不可用的等待时间。
 * @author 肖嘉威
 * @date 2026/11/28 00:56
 */
class MemoryLogWait {
    private var unavailableSince: Long? = null
    private var warned = false

    fun shouldWarn(now: Long = System.nanoTime()): Boolean {
        val since = unavailableSince ?: now.also { unavailableSince = it }
        if (warned || now - since < 60_000_000_000L) return false
        warned = true
        return true
    }

    fun reset() {
        unavailableSince = null
        warned = false
    }

    fun observe(fileName: String, available: Boolean, warn: (String) -> Unit) {
        if (available) reset()
        else if (shouldWarn()) warn("等待 $fileName 内存日志通道超过 1 分钟，通道仍未就绪")
    }
}
