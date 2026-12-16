package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.config.DRIVER_LOCK
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.dll.moveMouseChecked
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.service.GameResponseMonitor
import club.xiaojiawei.hs.app.service.GameTimeoutService
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.MouseUtil
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.ptr.IntByReference
import java.util.concurrent.CancellationException

/**
 * 将预览中的手动操作发送到采集画面对应的游戏窗口。
 * @author 肖嘉威
 * @date 2026/12/11 09:52
 */
internal class DesktopPreviewInput(
    val target: Target,
) {
    data class Target(val window: GameResponseMonitor.Window, val generation: Long, val width: Int, val height: Int)

    fun send(from: Pixel, to: Pixel, right: Boolean, active: () -> Boolean) {
        DRIVER_LOCK.lockInterruptibly()
        try {
            val window = HWND(Pointer(target.window.handle))
            val pid = IntByReference()
            val rect = RECT()
            val user = User32.INSTANCE
            fun checkTarget() {
                if (!active() || !isMessageMode() || !ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE)) {
                    throw CancellationException()
                }
                check(
                    !User32ExDll.INSTANCE.IsIconic(window) &&
                            user.GetWindowThreadProcessId(window, pid) != 0 && pid.value == target.window.pid &&
                            user.GetClientRect(window, rect) && rect.right == target.width && rect.bottom == target.height
                ) { "游戏客户区已变化，请等待新画面" }
                GameInputReadiness.shared.requireReady(target.window.handle)
                check(GameInputReadiness.shared.generation == target.generation) { "游戏画面已变化" }
            }

            checkTarget()
            val native = CSystemDll.INSTANCE
            check(native.isConnected()) { "消息模式需要先连接游戏注入" }
            val mode = MouseControlModeEnum.MESSAGE.code
            val speed = ConfigUtil.getInt(ConfigEnum.PAUSE_STEP)
            MouseUtil.invalidateMessagePosition()
            if (from == to) {
                moveMouseChecked(to.x, to.y, to.x, to.y, window, speed, mode)
                checkTarget()
                if (right) native.rightClick(to.x.toLong(), to.y.toLong(), window, mode)
                else native.leftClick(to.x.toLong(), to.y.toLong(), window, mode)
            } else {
                checkDragResult(::checkTarget) { canContinue, releaseError ->
                    native.simulateHumanDragMouse(
                        from.x, from.y, to.x, to.y, window, speed, mode, canContinue, releaseError,
                    )
                }
            }
        } finally {
            DRIVER_LOCK.unlock()
        }
    }

    companion object {
        fun isMessageMode(): Boolean =
            ConfigUtil.getString(ConfigEnum.MOUSE_CONTROL_MODE).equals(MouseControlModeEnum.MESSAGE.name, ignoreCase = true)

        fun target(frame: SharedFrame): Target? {
            val response = GameTimeoutService.response()
            val window = response.window ?: return null
            if (!response.canInput || response.generation != frame.generation) return null
            return Target(window, frame.generation, frame.image.width, frame.image.height)
        }
    }
}
