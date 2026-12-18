package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.EndedGameFlow

/**
 * 对局结束后按界面生命周期推进结算页，输入异常直接交给宿主处理。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class EndedGameNavigator(
    allowed: () -> Boolean,
    input: DesktopInput,
) {
    private val flow = EndedGameFlow(allowed, { input.exclusive(it) }) {
        val geometry = checkNotNull(input.geometry()) { "结算导航无法读取游戏窗口" }
        val locator = DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)
        val button = ModeNavigation.requireInput(locator, ModeNavigation.settlementControl, null)
            .sampleClick(geometry.width, geometry.height)
        input.move(geometry, button)
        input.beforeClick()
        val click = {
            if (input.geometry() != geometry) throw ConfirmationRejected("结算期间游戏窗口已改变")
            input.click(geometry, button)
        }
        click
    }

    fun arm() = flow.arm()
    fun cancel() = flow.cancel()
    fun tick(): Boolean = flow.tick()
}
