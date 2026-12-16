package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.ActionVisualEvidence
import club.xiaojiawei.hs.vision.capture.SharedFrames
import java.time.Duration
import java.time.Instant

/**
 * 对局认输菜单的画面检查端口。
 * @author 肖嘉威
 * @date 2026/10/30 00:32
 */
interface ConcedeMenuCheck : AutoCloseable {
    /**
     * 没有新鲜可用帧时返回 null；false 仅表示认输菜单未匹配。
     */
    fun current(): Boolean?

    /**
     * 记录已完成输入的帧边界，之后只接受更新画面。
     */
    fun opened()
}

/**
 * 使用共享新帧检查已标定的认输按钮。
 * @author 肖嘉威
 * @date 2026/10/30 00:32
 */
class OpenCvConcedeMenuCheck(
    private val templates: ConfirmationTemplates = ConfirmationTemplates.shared,
    frames: SharedGameFrames = SharedGameFrames.shared,
) : ConcedeMenuCheck {
    private val reader: SharedFrames.Lease
    private val template = ResultTemplates.all.single { it.id == ActionVisualEvidence.CONCEDE_MENU }
    private var openedAt: Instant? = null
    private var boundaryId: Long? = null

    init {
        templates.prepare(template)
        reader = frames.acquire(33)
    }

    override fun opened() {
        openedAt = Instant.now()
        boundaryId = reader.inputBoundary()?.id
    }

    override fun current(): Boolean? {
        if (openedAt != null && boundaryId == null) {
            boundaryId = reader.inputBoundary()?.id
            return null
        }
        val frame = reader.latest() ?: return null
        if (Duration.between(frame.capturedAt, Instant.now()).toMillis() > 200) return null
        if (boundaryId?.let { frame.id <= it } == true ||
            openedAt?.let { !frame.capturedAt.isAfter(it) } == true) return null
        val matched = templates.matches(template, frame)
        return matched.takeIf { reader.isCurrent(frame) }
    }

    override fun close() = reader.close()
}
