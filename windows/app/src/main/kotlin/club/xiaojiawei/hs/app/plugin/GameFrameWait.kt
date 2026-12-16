package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.vision.capture.SharedFrames
import java.time.Instant

/**
 * 取帧期间的短等待与窗口响应复查
 * @author 肖嘉威
 * @date 2026/11/19 21:19
 */
internal class GameFrameWait(private val nanoTime: () -> Long = System::nanoTime) {
    private var deadline = nanoTime() + 250_000_000L
    private var checkingResponse = false

    fun expired(reader: SharedFrames.Lease): Boolean {
        val time = nanoTime()
        if (reader.captureSuspended) {
            deadline = time + 250_000_000L
            checkingResponse = false
            return false
        }
        if (time < deadline) return false
        if (!checkingResponse) {
            reader.requestProbe()
            checkingResponse = true
            deadline = time + 500_000_000L
            return false
        }
        return true
    }
}

/**
 * 页面识别等待新画面；暂时无帧继续等待，由调用方取消或响应监控终止。
 */
internal fun SharedFrames.Lease.awaitGameFrame(
    after: Instant,
    checkCancelled: () -> Unit,
    sleep: (Long) -> Unit = Thread::sleep,
): SharedFrame {
    while (true) {
        checkCancelled()
        val frame = inputBoundary(after)
        captureFailure?.let { throw it }
        if (frame != null && isCurrent(frame)) return frame
        requestProbe()
        sleep(25)
    }
}
