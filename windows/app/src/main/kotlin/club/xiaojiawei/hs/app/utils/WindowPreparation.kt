package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val WS_EX_TOPMOST = 0x00000008

/**
 * 采集和鼠标输入前的窗口恢复与前台确认
 * @author 肖嘉威
 * @date 2026/11/12 17:26
 */
internal class WindowPreparation(
    private val exists: () -> Boolean,
    private val minimized: () -> Boolean,
    private val restore: () -> Unit,
    private val clientReady: () -> Boolean,
    private val foreground: () -> Boolean,
    private val topmost: () -> Boolean,
    private val bringToFront: () -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
    private val pause: () -> Unit = { Thread.sleep(25) },
) {
    fun awaitMouse(mouseMode: Int) {
        if (mouseMode == MouseControlModeEnum.MESSAGE.code) checkWindow() else await(requireForeground = true)
    }

    private fun checkWindow() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("等待窗口就绪已中断")
        if (!exists()) throw IOException("目标窗口已关闭")
    }

    fun await(requireForeground: Boolean) {
        val deadline = nanoTime() + TimeUnit.SECONDS.toNanos(2)
        var restoreRequested = false
        var foregroundRequested = false
        while (true) {
            checkWindow()
            if (minimized()) {
                if (!restoreRequested) {
                    restore()
                    restoreRequested = true
                }
            } else if (clientReady()) {
                if (!requireForeground || topmost() || foreground()) return
                if (!foregroundRequested) {
                    bringToFront()
                    foregroundRequested = true
                }
            }
            if (nanoTime() >= deadline) throw IOException("等待窗口恢复或置前超时")
            pause()
        }
    }
}

/**
 * 恢复最小化窗口并等待有效客户区，真实输入需要窗口置顶或位于前台。
 */
private fun windowPreparation(window: WinDef.HWND): WindowPreparation {
    val user = User32.INSTANCE
    return WindowPreparation(
        exists = { user.IsWindow(window) },
        minimized = { User32ExDll.INSTANCE.IsIconic(window) },
        restore = { user.ShowWindow(window, WinUser.SW_RESTORE) },
        clientReady = {
            val rect = WinDef.RECT()
            user.IsWindowVisible(window) && user.GetClientRect(window, rect) &&
                    rect.right > rect.left && rect.bottom > rect.top
        },
        foreground = { user.GetForegroundWindow() == window },
        topmost = { user.GetWindowLong(window, WinUser.GWL_EXSTYLE) and WS_EX_TOPMOST != 0 },
        bringToFront = { CSystemDll.INSTANCE.frontWindow(window) },
    )
}

internal fun prepareWindow(window: WinDef.HWND) = windowPreparation(window).await(requireForeground = false)

/**
 * 按鼠标后端准备窗口，消息输入允许后台执行。
 */
internal fun prepareMouseWindow(window: WinDef.HWND?, mouseMode: Int) {
    windowPreparation(requireNotNull(window) { "缺少鼠标输入窗口" }).awaitMouse(mouseMode)
}
