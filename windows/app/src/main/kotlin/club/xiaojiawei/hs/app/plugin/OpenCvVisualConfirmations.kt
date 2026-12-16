package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.ActionVisualEvidence
import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.runtime.ConfirmationOperationEnum
import club.xiaojiawei.hs.runtime.VisualFrameSequence
import java.time.Duration
import java.time.Instant

/**
 * 使用本地模板确认操作的画面证据
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
class OpenCvVisualConfirmations(
    private val templates: ConfirmationTemplates = ConfirmationTemplates.shared,
    private val frames: SharedGameFrames = SharedGameFrames.shared,
    private val borders: BorderRules = BorderRules.shared,
) : VisualConfirmationFactory {
    override fun prepare(target: VisualTarget, checkCancelled: () -> Unit): VisualConfirmation {
        val description = buildString {
            append(target.operation.label)
            target.variant?.let { append("，变体=$it") }
            target.candidateCount?.let { append("，候选数=$it") }
        }
        val results = VisualConfirmationLog(target.operation.visualLogSetting, actionLogMarker)
        results.report(description, "开始检查")
        val matches: (SharedFrame) -> Boolean
        val choiceBorder = target.operation.choiceBorder
        if (choiceBorder != null) {
            val profile = borders.load(choiceBorder, candidateCount = target.candidateCount)
            matches = { frame ->
                BorderSignalEnum.READY in BorderColorDetector.signals(frame.image, profile, target, borders)
            }
        } else {
            templates.prepare(target)
            matches = { frame -> templates.matches(target, frame) }
        }
        val disappearance = ActionVisualEvidence.confirmsDisappearance(target.operation)
        val stable = target.operation.name.startsWith("ENTER_")
        val reader = frames.acquire(if (stable) 50 else 33)
        try {
            val captureWait = GameFrameWait()
            val baseline = if (choiceBorder == null) VisualFrameSequence.baseline(checkCancelled, reader::latest) {
                reader.captureFailure != null || captureWait.expired(reader)
            } else null
            val baselineMatched = ActionVisualEvidence.usesBaselineMatch(target.operation) &&
                    (baseline?.let { matches(it) } ?: true)
            if (ActionVisualEvidence.usesBaselineMatch(target.operation)) baseline?.let {
                results.report(description, "基准画面匹配=$baselineMatched", it.id)
            }
            val evidence = VisualFrameSequence<Instant>(stable, baseline?.id, baselineMatched, disappearance) { status, frame ->
                results.report(description, status, frame)
            }
            return object : VisualConfirmation {
                private var waitingForFrame = baseline == null
                override val waitingForResponse: Boolean
                    get() = reader.captureSuspended || waitingForFrame && reader.captureFailure == null
                private var closed = false

                @Synchronized
                override fun hasResultFrame(): Boolean {
                    if (closed) return false
                    val frame = reader.latest() ?: return false
                    return reader.captureFailure == null && reader.isCurrent(frame) &&
                            VisualEvidenceTracker.isFresh(Duration.between(frame.capturedAt, Instant.now()))
                }

                private var captureGeneration = reader.captureGeneration

                private fun report(result: String, frame: SharedFrame? = null) {
                    results.report(description, result, frame?.id)
                }

                private fun refreshCapture(): Boolean {
                    val generation = reader.captureGeneration
                    if (generation != captureGeneration) {
                        captureGeneration = generation
                        evidence.resetCapture()
                        waitingForFrame = true
                    }
                    return !reader.captureSuspended
                }

                @Synchronized
                override fun inputCompleted(at: Instant) {
                    check(!closed) { "视觉检查已关闭" }
                    evidence.inputCompleted(at)
                    establishInputBoundary()
                }

                private fun establishInputBoundary() {
                    val boundary = reader.inputBoundary().also { waitingForFrame = it == null } ?: return
                    evidence.boundary(boundary.id, boundary.capturedAt)
                }

                @Synchronized
                override fun poll(): Boolean {
                    check(!closed) { "视觉检查已关闭" }
                    if (!refreshCapture()) {
                        report("采集已暂停")
                        return false
                    }
                    if (target.operation == ConfirmationOperationEnum.MULLIGAN && !evidence.hasInput) {
                        report("等待换牌输入完成")
                        return false
                    }
                    if (evidence.waitingForBoundary) {
                        establishInputBoundary()
                        report("等待输入后的新画面")
                        return false
                    }
                    val frame = reader.latest().also { waitingForFrame = it == null }
                    if (frame == null) {
                        report("尚无画面")
                        return false
                    }
                    return evidence.observe(frame.id, frame.capturedAt, { matches(frame) }, {
                        reader.isCurrent(frame) && VisualEvidenceTracker.isFresh(Duration.between(frame.capturedAt, Instant.now()))
                    })
                }

                @Synchronized
                override fun current(): Boolean? {
                    check(!closed) { "视觉检查已关闭" }
                    if (!refreshCapture()) {
                        report("采集已暂停")
                        return null
                    }
                    val frame = if (target.operation == ConfirmationOperationEnum.CHOOSE_ONE_READY) {
                        reader.inputBoundary()
                    } else reader.latest()
                    waitingForFrame = frame == null
                    if (frame == null) {
                        report("尚无画面")
                        return null
                    }
                    return evidence.current(
                        frame.id, Duration.between(frame.capturedAt, Instant.now()),
                        { matches(frame) }, { reader.isCurrent(frame) },
                    )
                }

                @Synchronized
                override fun close() {
                    if (closed) return
                    closed = true
                    reader.close()
                }
            }
        } catch (failure: Throwable) {
            reader.close()
            throw failure
        }
    }

}
