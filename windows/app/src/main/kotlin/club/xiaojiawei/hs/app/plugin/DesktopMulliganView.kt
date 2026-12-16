package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.ActionVisualEvidence
import club.xiaojiawei.hs.common.geometry.PixelRect
import java.time.Duration
import java.time.Instant

/**
 * 读取桌面换牌画面。
 * @author 肖嘉威
 * @date 2026/11/28 23:29
 */
interface DesktopMulliganView : AutoCloseable {
    data class Selection(val frameId: Long, val visible: Boolean)

    fun nextFrame(previous: Selection?): Selection?

    fun inputCompleted()
}

internal class OpenCvMulliganView(
    private val regions: List<PixelRect>,
    private val templates: ConfirmationTemplates = ConfirmationTemplates.shared,
    frames: SharedGameFrames = SharedGameFrames.shared,
) : DesktopMulliganView {
    private val template = ResultTemplates.all.single { it.id == ActionVisualEvidence.MULLIGAN_SCREEN }
    private val reader = run {
        templates.prepare(template)
        frames.acquire(33)
    }
    private var boundary: Instant? = null

    override fun nextFrame(previous: DesktopMulliganView.Selection?): DesktopMulliganView.Selection? {
        val frame = reader.latest()
        reader.captureFailure?.let { throw ConfirmationRejected(it.message.orEmpty(), it) }
        if (frame == null || frame.id <= (previous?.frameId ?: -1L) || !fresh(frame) ||
            boundary?.let(frame.capturedAt::isAfter) == false) return null
        val visible = templates.matches(template, frame)
        if (visible) {
            val image = frame.image
            val bounds = PixelRect(0, 0, image.width, image.height)
            check(regions.all(bounds::contains)) { "起手牌位置超出客户区" }
        }
        if (!reader.isCurrent(frame) || !fresh(frame)) return null
        return DesktopMulliganView.Selection(frame.id, visible)
    }

    override fun inputCompleted() {
        boundary = Instant.now()
    }

    override fun close() = reader.close()

    private fun fresh(frame: SharedFrame) =
        VisualEvidenceTracker.isFresh(Duration.between(frame.capturedAt, Instant.now()))
}
