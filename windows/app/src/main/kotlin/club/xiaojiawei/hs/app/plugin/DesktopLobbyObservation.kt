package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.runtime.GamePageEnum
import java.time.Instant

/**
 * 在桌面游戏的新画面中识别大厅控件。
 * @author 肖嘉威
 * @date 2026/11/27 12:37
 */
internal object DesktopLobbyObservation {
    fun clickFormat(control: PageControlRef, checkPage: () -> Unit) {
        checkPage()
        val screen = Mode.requestScreen()
        val source = ModeNavigation.current(screen.shared())
        if (screen.pending != null || source != GamePageEnum.TOURNAMENT)
            throw GameResponseUnavailable("当前不在传统对战规则选择页面")
        val templates = ConfirmationTemplates.shared
        templates.prepare(ResultTemplates.CONSTRUCTED_FORMAT_PICKER)
        SharedGameFrames.shared.acquire(50).use { frames ->
            val frame = frames.awaitGameFrame(Instant.now(), checkPage)
            val image = frame.image
            val locator = DesktopGameLayout.locator(image.width, image.height, templates.visualLayout)
                ?: throw GameResponseUnavailable("无法加载规则选择布局")
            val input = templates.formatInput(image, locator, control, source)
            GameUtil.leftPagePixelClick(input, image.width, image.height) {
                checkPage()
                if (Mode.requestScreen() != screen || !frames.isCurrent(frame))
                    throw GameResponseUnavailable("识别规则选择期间游戏画面已改变")
            } ?: throw GameResponseUnavailable("未能点击规则选择按钮：${control.id}")
        }
    }

    fun matches(template: ResultTemplateRef, checkPage: () -> Unit): Boolean {
        val templates = ConfirmationTemplates.shared
        checkPage()
        templates.prepare(template)
        SharedGameFrames.shared.acquire(50).use { frames ->
            val frame = frames.awaitGameFrame(Instant.now(), checkPage)
            val matched = templates.matches(template, frame)
            checkPage()
            if (!frames.isCurrent(frame)) throw GameResponseUnavailable("识别期间游戏画面已改变")
            return matched
        }
    }
}
