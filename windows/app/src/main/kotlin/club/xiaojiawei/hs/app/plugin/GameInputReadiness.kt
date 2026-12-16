package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.service.GameTimeoutService
import club.xiaojiawei.hs.vision.capture.CaptureGate
import club.xiaojiawei.hs.vision.capture.SharedFrames
import java.time.Duration

/**
 * 游戏输入前的响应与恢复画面检查
 * @author 肖嘉威
 * @date 2026/11/19 21:29
 */
internal class GameInputReadiness(
    private val frames: SharedGameFrames,
    private val gate: CaptureGate,
    private val responsive: () -> Boolean,
    private val window: () -> Long?,
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleep: (Long) -> Unit = Thread::sleep,
) : AutoCloseable {
    private var reader: SharedFrames.Lease? = null
    val generation: Long get() = gate.current().generation
    val isReady: Boolean get() = responsive() && gate.current().allowed

    @Synchronized
    fun poll(): Boolean {
        if (isReady) {
            close()
            return true
        }
        val lease = reader ?: frames.acquire(33).also { reader = it }
        lease.latest()
        lease.captureFailure?.let { throw it }
        return isReady.also { if (it) close() }
    }

    fun await(checkAllowed: () -> Unit, timeout: Duration? = Duration.ofSeconds(5)) {
        val deadline = timeout?.let { nanoTime() + it.toNanos() }
        val expectedWindow = window()
        while (true) {
            checkAllowed()
            if (expectedWindow != null && window() != expectedWindow)
                throw GameResponseUnavailable("等待响应期间游戏窗口已改变")
            if (poll()) {
                checkAllowed()
                return
            }
            if (deadline != null && nanoTime() >= deadline) throw GameResponseUnavailable("等待游戏响应或恢复画面超时")
            sleep(25)
        }
    }

    fun requireReady(handle: Long) {
        if (!isReady || window() != handle) throw GameResponseUnavailable("游戏尚未恢复响应和有效画面，未发送后续输入")
    }

    @Synchronized
    override fun close() {
        reader?.close()
        reader = null
    }

    companion object {
        val shared by lazy {
            GameInputReadiness(
                SharedGameFrames.shared, GameCaptureGate,
                { GameTimeoutService.response().canInput },
                { GameTimeoutService.response().window?.handle },
            )
        }
    }
}

/**
 * 游戏响应中断导致输入暂时不可用
 * @author 肖嘉威
 * @date 2026/11/19 21:29
 */
internal typealias GameResponseUnavailable = club.xiaojiawei.hs.runtime.GameResponseUnavailable
