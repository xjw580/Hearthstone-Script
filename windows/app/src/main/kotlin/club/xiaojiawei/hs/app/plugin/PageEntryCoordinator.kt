package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.enums.ModeEnum
import java.util.concurrent.CompletionStage
import club.xiaojiawei.hs.automation.PageEntryCoordinator as SharedPageEntryCoordinator

/**
 * 将桌面页面和请求映射到共享入场协调器。
 * @author 肖嘉威
 * @date 2026/11/17 20:07
 */
class PageEntryCoordinator(screen: () -> RequestScreen) {
    private val entries = SharedPageEntryCoordinator { screen().shared() }

    fun track(mode: ModeEnum, request: ActionRequest) {
        entries.track(mode.name, (request as? DesktopActionRequest)?.request ?: request)
    }

    fun prepare(state: RequestScreen, create: () -> ActionRequest): CompletionStage<Boolean> =
        entries.prepare(state.shared()) {
            val request = create()
            (request as? DesktopActionRequest)?.request ?: request
        }

    fun claim(state: RequestScreen, ready: CompletionStage<Boolean>): Boolean = entries.claim(state.shared(), ready)

    fun clear() = entries.clear()
}
