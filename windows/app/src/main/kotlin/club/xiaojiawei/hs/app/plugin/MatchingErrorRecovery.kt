package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.MatchingErrorDismissal
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import club.xiaojiawei.hs.runtime.LobbyMatching
import club.xiaojiawei.hs.vision.capture.FramePixels
import java.time.Clock
import java.time.Duration
import java.time.Instant

typealias MatchingErrorRecovery = club.xiaojiawei.hs.automation.MatchingErrorRecovery
typealias MatchingErrorCheck = club.xiaojiawei.hs.automation.MatchingErrorCheck

/**
 * 使用共享新帧确认指定错误弹窗消失
 * @author 肖嘉威
 * @date 2026/10/29 18:36
 */
class OpenCvMatchingErrorRecovery(
    private val clickConfirm: (ProjectedInput, Int, Int, () -> Unit) -> Unit,
    private val templates: ConfirmationTemplates = ConfirmationTemplates.shared,
    private val frames: SharedGameFrames = SharedGameFrames.shared,
    private val clock: Clock = Clock.systemUTC(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val matches: (FramePixels) -> Boolean = {
        templates.matches(ResultTemplates.MATCHING_ERROR, it)
    },
    private val initialFrameTimeout: Duration? = null,
) : MatchingErrorRecovery {
    override fun open(checkCancelled: () -> Unit): MatchingErrorCheck {
        checkCancelled()
        templates.prepare(ResultTemplates.MATCHING_ERROR)
        checkCancelled()
        val lease = frames.acquire(50)
        return object : MatchingErrorCheck {
            override fun dismissIfPresent(): Boolean {
                var clickedAt = Instant.MIN
                var lastFrame = Long.MIN_VALUE
                lateinit var confirmation: () -> Unit
                return MatchingErrorDismissal(
                    checkCancelled = checkCancelled,
                    readInitial = {
                        val deadline = initialFrameTimeout?.let { nanoTime() + it.toNanos() }
                        val frame = lease.awaitGameFrame(clock.instant(), {
                            checkCancelled()
                            if (deadline != null && nanoTime() >= deadline) {
                                throw GameResponseUnavailable("无法取得匹配错误检测画面")
                            }
                        }, sleep)
                        val matched = matches(frame.image)
                        if (matched) {
                            val button = templates.popupButton(LobbyMatching.ERROR_CONTROL, frame)
                            confirmation = {
                                clickConfirm(button, frame.image.width, frame.image.height) {
                                    checkCancelled()
                                    if (!lease.isCurrent(frame)) throw GameResponseUnavailable("匹配错误弹窗画面已失效")
                                }
                            }
                        }
                        if (!lease.isCurrent(frame)) throw GameResponseUnavailable("匹配错误检测期间游戏响应状态已改变")
                        lastFrame = frame.id
                        matched
                    },
                    dismiss = {
                        confirmation()
                        clickedAt = clock.instant()
                    },
                    readAfterDismissal = read@{ timeout ->
                        val deadline = nanoTime() + timeout.toNanos()
                        while (true) {
                            checkCancelled()
                            val current = lease.latest()
                            lease.captureFailure?.let { throw it }
                            if (current != null && current.id > lastFrame && !current.capturedAt.isBefore(clickedAt)) {
                                lastFrame = current.id
                                val present = matches(current.image)
                                if (lease.isCurrent(current)) return@read present
                            }
                            if (nanoTime() >= deadline) return@read null
                            sleep(25)
                        }
                        @Suppress("UNREACHABLE_CODE")
                        null
                    },
                    nanoTime = nanoTime,
                ).dismissIfPresent()
            }

            override fun close() = lease.close()
        }
    }
}
