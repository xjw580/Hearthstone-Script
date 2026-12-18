package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.LobbyPageEntry
import club.xiaojiawei.hs.automation.LobbyInputLog
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.PageEntryPreparation

/**
 * 提供共享大厅入场所需的桌面画面、模板和鼠标输入。
 * @author 肖嘉威
 * @date 2026/11/28 22:56
 */
internal object DesktopLobbyPageEntry {
    fun prepare(preparation: PageEntryPreparation) {
        if (!preparation.requiresVisual) return
        val templates = ConfirmationTemplates.shared
        val page = preparation.page
        val check = "${page.operation.label}入场检查"
        val (resultRefs, objectRef) = LobbyPageEntry.probes(page).configured(
            result = { id ->
                templates.configured(check, id, ResultTemplates.all.firstOrNull { it.id == id })
            },
            closeButton = { id ->
                templates.configured(check, id, ObjectTemplates.all.firstOrNull { it.id == id })
            },
        ) ?: run {
            preparation.awaitConfirmation()
            return
        }
        SharedGameFrames.shared.acquire(if (page == GamePageEnum.HUB) 100 else 50).use { frames ->
            preparation.awaitConfirmation {
                val frame = frames.inputBoundary(preparation.capturedAfter)
                frames.captureFailure?.let { throw it }
                if (frame == null) return@awaitConfirmation PageEntryPreparation.CheckEnum.WAIT
                val width = frame.image.width
                val height = frame.image.height
                fun click(button: ProjectedInput) = GameUtil.leftPagePixelClick(button, width, height) {
                    preparation.checkCancelled()
                    if (!frames.isCurrent(frame)) throw GameResponseUnavailable("关闭弹窗前画面已失效")
                }

                LobbyPageEntry.inspect(
                    page,
                    matches = { id -> resultRefs[id]?.let { templates.matches(it, frame) } == true },
                    locate = { id ->
                        objectRef?.takeIf { it.id == id }?.let {
                            templates.detectObjectTemplate(it, frame.image).maxByOrNull { match -> match.score }
                        }
                    },
                    dismissControl = { id, control ->
                        preparation.dismiss(id) {
                            val button = templates.popupButton(control, frame)
                            val point = click(button)
                                ?: throw GameResponseUnavailable("弹窗按钮未接收输入：${control.id}")
                            LobbyInputLog.dismissControl(page.mode, id, control.id, point.x, point.y, frame.id)
                        }
                    },
                    dismissObject = { id, button ->
                        preparation.dismiss(id) {
                            val bounds = CoordinateTransform.viewport(width, height).pixelRect(button.rect)
                            val center = bounds.midpoint()
                            val point = click(ProjectedInput(center, bounds))
                            LobbyInputLog.dismissObject(
                                page.mode,
                                id,
                                (point?.x ?: center.x).toDouble(),
                                (point?.y ?: center.y).toDouble(),
                                frame.id,
                                point != null
                            )
                        }
                    },
                )
            }
        }
    }
}
