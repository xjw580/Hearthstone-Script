package club.xiaojiawei.hs.runtime

import java.time.Instant
import java.util.concurrent.CancellationException

/**
 * 持有模板和画面来源的视觉检查
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
interface VisualConfirmation : AutoCloseable {
    /**
     * 游戏无响应时暂停页面重试输入，仍由调用方管理请求截止时间。
     */
    val waitingForResponse: Boolean get() = false

    /**
     * 当前是否可以取得结果确认画面。
     */
    fun hasResultFrame(): Boolean = true

    /**
     * 最终输入完成后建立结果帧边界；准备时的画面仍用于对象变化对照。
     */
    fun inputCompleted(at: Instant) {}

    fun poll(): Boolean

    /**
     * 当前帧是否仍处于目标状态；不保留过去已经取得的证据。
     */
    fun current(): Boolean? = throw UnsupportedOperationException("此视觉检查不支持当前页面定位")
}

class GameResponseUnavailable(message: String) : CancellationException(message)

class VisualConfirmationLog(private val enabled: () -> Boolean, private val debug: (String) -> Unit) {
    private val results = mutableMapOf<String, String>()

    @Synchronized
    fun report(check: String, result: String, frameId: Long? = null) {
        if (!enabled()) {
            results.remove(check)
            return
        }
        if (results.put(check, result) == result) return
        debug("视觉确认：$check，$result" + (frameId?.let { "，帧=$it" } ?: ""))
    }
}
