package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.automation.ActionVisualEvidence
import club.xiaojiawei.hs.automation.ActionReadiness
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import java.io.IOException
import java.time.Duration
import java.time.Instant

/**
 * 使用对手回合模板检查结束回合按钮。
 * @author 肖嘉威
 * @date 2026/11/7 02:16
 */
internal class EndTurnReadiness(
    private val frames: SharedGameFrames = SharedGameFrames.shared,
    private val templates: ConfirmationTemplates = ConfirmationTemplates.shared,
) {
    fun await(
        policy: InputReadinessPolicyEnum, timeout: Duration, clearPointer: (() -> Unit)? = null, checkAllowed: () -> Unit
    ) {
        if (policy == InputReadinessPolicyEnum.IGNORE) return
        val template = ResultTemplates.all.single { it.id == ActionVisualEvidence.OPPONENT_TURN }
        try {
            templates.prepare(template)
        } catch (failure: IOException) {
            log.warn(marker = actionLogMarker) { "跳过结束回合按钮就绪检查：${failure.message}" }
            return
        }
        try {
            frames.acquire(33).use { reader ->
                var startedAt = Instant.now()
                var move = clearPointer
                var captureWait = GameFrameWait()
                var deadline = System.nanoTime() + timeout.toNanos()
                var beforeMoveFrame: Long? = null
                ActionReadiness.awaitEndTurn(
                    policy, expired = { System.nanoTime() >= deadline }, checkAllowed = checkAllowed,
                    captureExpired = { captureWait.expired(reader) },
                    sample = sample@{
                        val frame = reader.latest()
                        reader.captureFailure?.let { throw ConfirmationRejected("结束回合按钮检查未通过：${it.message}") }
                        if (frame == null || frame.id == beforeMoveFrame || frame.capturedAt.isBefore(startedAt) ||
                            !VisualEvidenceTracker.isFresh(Duration.between(frame.capturedAt, Instant.now())) ||
                            !reader.isCurrent(frame)
                        ) return@sample null
                        move?.let { clear ->
                            beforeMoveFrame = frame.id
                            val start = System.nanoTime()
                            clear()
                            deadline += System.nanoTime() - start
                            move = null
                            startedAt = Instant.now()
                            captureWait = GameFrameWait()
                            return@sample null
                        }
                        templates.matches(template, frame).takeIf { reader.isCurrent(frame) }
                    },
                )
            }
        } catch (failure: IOException) {
            throw ConfirmationRejected(failure.message.orEmpty(), failure)
        }
    }

}
