package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 离线检测、重连等待与总超时控制
 * @author 肖嘉威
 * @date 2026/11/12 00:00
 */
class OfflineReconnectMonitor<F : Any>(
    private val frameId: (F) -> Long,
    private val capturedAt: (F) -> Instant,
    private val intervalMillis: () -> Long = { TimeUnit.SECONDS.toMillis(DEFAULT_INTERVAL_SECONDS) },
    private val timeoutMillis: () -> Long = { TimeUnit.SECONDS.toMillis(DEFAULT_TIMEOUT_SECONDS) },
    private val latestFrame: () -> F?,
    private val matchesOffline: (F) -> Boolean,
    private val matchesDisconnected: (F) -> Boolean,
    private val clickReconnect: (F) -> Boolean,
    private val restart: (F) -> Boolean,
    private val isActive: () -> Boolean,
    private val onDetectionFailure: (Exception) -> Unit = {},
    private val clock: Clock = Clock.systemUTC(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val isCurrent: (F) -> Boolean = { true },
    private val disconnectDialog: Dialog<F>? = null,
    private val matchingErrorDialog: Dialog<F>? = null,
    private val reconnectingDialog: Dialog<F>? = null,
    private val acquireRecovery: (() -> AutoCloseable)? = null,
) : AutoCloseable {
    class Dialog<F>(val matches: (F) -> Boolean, val dismiss: (F) -> Boolean)

    private var recovery: AutoCloseable? = null
    private var deadline: Long? = null
    private var cancelSent = false
    private var lastFrameId = -1L
    private var frameAfter = Instant.MIN
    private var lastDetectionFailure: Pair<Class<out Exception>, String?>? = null

    @Volatile
    private var closed = false

    /**
     * 返回下一次检测的等待毫秒数；停止或超时重启后返回空。
     */
    fun poll(): Long? {
        if (closed || !isActive()) return null
        val offline = try {
            val frame = latestFrame()
            if (frame == null || !current(frame) || frameId(frame) <= lastFrameId ||
                capturedAt(frame).isBefore(frameAfter)
            ) {
                return delay(100, false)
            }
            lastFrameId = frameId(frame)
            if (disconnectDialog?.matches(frame) == true) {
                if (closed || !isActive()) return null
                beginRecovery()
                if (!current(frame) || !disconnectDialog.dismiss(frame)) return delay(100, false)
                lastDetectionFailure = null
                log.info("检测到断开连接弹窗，已点击断开连接控件")
                return delay(1_000)
            }
            if (matchingErrorDialog?.matches(frame) == true) {
                if (closed || !isActive()) return null
                beginRecovery()
                if (!current(frame)) return delay(100, false)
                val dismissed = try {
                    matchingErrorDialog.dismiss(frame)
                } catch (_: GameResponseUnavailable) {
                    return delay(intervalMillis())
                }
                if (!dismissed) return delay(100, false)
                lastDetectionFailure = null
                return delay(1_000)
            }
            val progress = reconnectingDialog?.takeIf { it.matches(frame) }
            val disconnected = (deadline != null || progress != null || recovery != null) && matchesDisconnected(frame)
            if (progress != null) {
                if (closed || !isActive()) return null
                beginRecovery()
                if (!current(frame)) return delay(100, false)
                if (deadline == null) deadline = reconnectDeadline()
                if (!disconnected && !cancelSent) {
                    if (!progress.dismiss(frame)) return delay(100, false)
                    cancelSent = true
                    lastDetectionFailure = null
                    log.info("断线图标已消失，已点击取消重连")
                    return delay(1_000)
                }
                if (expired()) return restartAfter(frame)
                return delay(GameWorkflow.RECONNECT_RETRY_MILLIS)
            }
            val matched = matchesOffline(frame)
            if (!current(frame)) return delay(100, false)
            lastDetectionFailure = null
            cancelSent = false
            if (disconnected && deadline == null) deadline = reconnectDeadline()
            if (!disconnected && !matched) {
                deadline = null
                endRecovery()
            }
            if (expired()) return restartAfter(frame)
            frame.takeIf { matched }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (failure: Exception) {
            onDetectionFailure(failure)
            val cause = failure.javaClass to failure.message
            if (cause != lastDetectionFailure) {
                lastDetectionFailure = cause
                reportDetectionFailure(failure)
            }
            return delay(if (deadline == null) intervalMillis() else GameWorkflow.RECONNECT_RETRY_MILLIS)
        }
        if (offline == null) {
            return delay(if (deadline == null) intervalMillis() else GameWorkflow.RECONNECT_RETRY_MILLIS)
        }
        if (closed || !isActive()) return null
        beginRecovery()
        val cutoff = deadline ?: reconnectDeadline()
        if (nanoTime() >= cutoff) {
            return restartAfter(offline)
        }
        if (!current(offline)) return delay(100, false)
        if (!clickReconnect(offline)) return delay(100, false)
        log.info("检测到离线状态，已发送重新连接点击")
        deadline = cutoff
        return delay(1_000)
    }

    private fun reconnectDeadline() = nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis())

    private fun expired() = deadline?.let { nanoTime() >= it } == true

    private fun restartAfter(frame: F): Long? {
        if (closed || !isActive()) return null
        if (!current(frame) || !restart(frame)) return delay(100, false)
        close()
        return null
    }

    private fun current(frame: F): Boolean =
        isCurrent(frame) && isFresh(Duration.between(capturedAt(frame), clock.instant()))

    private fun delay(millis: Long, waitForNewFrame: Boolean = true): Long {
        val duration = deadline?.let {
            val remaining = it - nanoTime()
            if (remaining <= 0) millis else minOf(millis, TimeUnit.NANOSECONDS.toMillis(remaining))
        } ?: millis
        if (waitForNewFrame) frameAfter = clock.instant().plusMillis(duration)
        return duration
    }

    private fun beginRecovery() {
        if (recovery == null) recovery = acquireRecovery?.invoke()
    }

    private fun endRecovery() {
        recovery?.close()
        recovery = null
    }

    override fun close() {
        closed = true
        endRecovery()
    }

    fun pollOrRetry(isCancellation: (Throwable) -> Boolean, requiresUser: (Throwable) -> Boolean): Long? =
        try {
            poll()
        } catch (failure: Exception) {
            when {
                !isActive() || isCancellation(failure) -> null
                requiresUser(failure) -> {
                    reportUnavailable(failure)
                    null
                }
                else -> {
                    log.warn("离线检测失败，稍后重试", failure)
                    GameWorkflow.RECONNECT_RETRY_MILLIS
                }
            }
        }

    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 5L
        const val DEFAULT_TIMEOUT_SECONDS = 20L
        private val log = LoggerFactory.getLogger(OfflineReconnectMonitor::class.java)
        private val maxFrameAge = Duration.ofMillis(500)

        fun isFresh(age: Duration): Boolean = !age.isNegative && age <= maxFrameAge

        fun restartAfterTimeout(restart: () -> Unit) {
            log.info("重新连接超时，准备重启游戏")
            restart()
        }

        fun reportUnavailable(failure: Exception) {
            log.warn("离线检测不可用，其他任务继续运行", failure)
        }

        fun reportDetectionFailure(failure: Exception) {
            log.warn("离线检测失败，跳过本次检测：{}", failure.message ?: failure.javaClass.simpleName, failure)
        }
    }
}
