package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.ConcedeSubmission
import club.xiaojiawei.hs.runtime.visual.PageControls
import java.io.IOException

/**
 * 确认游戏菜单后提交认输输入。
 * @author 肖嘉威
 * @date 2026/10/30 00:45
 */
object ConcedeMenuFlow {
    /**
     * 调用者持有 input.exclusive 锁，通过 checkAllowed 在离开对局时终止重试。
     */
    fun submit(
        input: DesktopInput,
        geometry: ClientGeometry,
        menuFactory: () -> ConcedeMenuCheck = { OpenCvConcedeMenuCheck() },
        checkAllowed: () -> Unit,
        onSubmitted: () -> Unit,
    ) = submit(input, geometry, menuFactory, checkAllowed, beforeSubmit = {}, onSubmitted = onSubmitted)

    internal fun submit(
        input: DesktopInput,
        geometry: ClientGeometry,
        menuFactory: () -> ConcedeMenuCheck,
        checkAllowed: () -> Unit,
        retry: Boolean = true,
        ended: () -> Boolean = { false },
        beforeSubmit: () -> Unit,
        onSubmitted: () -> Unit,
    ) {
        val menuCheck = try {
            menuFactory()
        } catch (failure: IOException) {
            throw ConfirmationRejected(failure.message.orEmpty(), failure)
        } catch (failure: UnsupportedOperationException) {
            throw ConfirmationRejected(failure.message.orEmpty(), failure)
        }
        menuCheck.use { menu ->
            val locator = DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)
            fun locateButton(control: PageControlRef) = ModeNavigation.requireInput(locator, control, null)
                .sampleClick(geometry.width, geometry.height)

            fun validate() {
                checkAllowed()
                if (input.geometry() != geometry)
                    throw ConfirmationRejected("投降菜单操作期间游戏窗口已改变")
            }

            ConcedeSubmission.submit(
                validate = ::validate,
                currentMenu = menu::current,
                retry = retry,
                ended = ended,
                openMenu = {
                    val gear = locateButton(PageControls.Common.SETTINGS)
                    input.move(geometry, gear)
                    input.beforeClick()
                    validate()
                    input.click(geometry, gear)
                    input.move(geometry, DesktopActionLayout.visualPointer(geometry))
                    menu.opened()
                },
                prepareConcede = {
                    val button = locateButton(PageControls.Match.CONCEDE)
                    input.move(geometry, button)
                    input.beforeClick()
                    validate()
                    val click = {
                        input.click(geometry, button)
                        if (retry) {
                            input.move(geometry, DesktopActionLayout.visualPointer(geometry))
                            menu.opened()
                        }
                    }
                    click
                },
                beforeSubmit = beforeSubmit,
                onSubmitted = onSubmitted,
            )
        }
    }
}
