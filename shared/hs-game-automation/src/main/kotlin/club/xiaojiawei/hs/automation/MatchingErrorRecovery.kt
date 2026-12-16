package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import java.time.Duration

/**
 * 打开匹配错误画面检查所需的宿主资源。
 * @author 肖嘉威
 * @date 2026/11/28 22:57
 */
fun interface MatchingErrorRecovery {
    fun open(checkCancelled: () -> Unit): MatchingErrorCheck
}

interface MatchingErrorCheck : AutoCloseable {
    fun dismissIfPresent(): Boolean
}

class MatchingErrorDismissal(
    private val checkCancelled: () -> Unit,
    private val readInitial: () -> Boolean,
    private val dismiss: () -> Unit,
    private val readAfterDismissal: (Duration) -> Boolean?,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    fun dismissIfPresent(): Boolean {
        checkCancelled()
        if (!readInitial()) return false
        checkCancelled()
        LobbyInputLog.logger.info("发现开始游戏错误弹窗，点击确认按钮")
        dismiss()
        val deadline = nanoTime() + Duration.ofSeconds(5).toNanos()
        while (true) {
            checkCancelled()
            val present = readAfterDismissal(Duration.ofNanos((deadline - nanoTime()).coerceAtLeast(0)))
                ?: throw GameResponseUnavailable("未取得关闭匹配错误弹窗后的新画面")
            checkCancelled()
            if (!present) return true
            if (nanoTime() >= deadline) throw ActionInputRejected("未确认关闭匹配错误弹窗")
        }
    }
}
