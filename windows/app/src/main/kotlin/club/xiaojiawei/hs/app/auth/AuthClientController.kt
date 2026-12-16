package club.xiaojiawei.hs.app.auth

import club.xiaojiawei.hs.app.dll.UiAutomationDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.utils.UiAutomation
import club.xiaojiawei.hs.app.utils.UiControlTypeEnum
import club.xiaojiawei.hs.app.utils.UiDirectionEnum
import club.xiaojiawei.hs.app.utils.UiIntPropertyEnum
import club.xiaojiawei.hs.app.utils.UiStringPropertyEnum
import club.xiaojiawei.hs.app.utils.UiToggleStateEnum
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.io.FileNotFoundException
import java.time.Duration
import java.util.concurrent.TimeoutException

/**
 * 战网窗口的登录操作和界面账号读取
 * @author 肖嘉威
 * @date 2026/11/9 10:40
 */
internal object AuthClientController {

    private val automation = UiAutomation {
        try {
            UiAutomationDll.instance
        } catch (_: FileNotFoundException) {
            AuthTransport.fail("RUNTIME_NOT_FOUND")
        }
    }

    fun identity(pid: Int, timeout: Duration, includeBattleTag: Boolean): ClientAccount = try {
        automation.call(timeout) { Client(pid, this).identity(includeBattleTag) }
    } catch (_: TimeoutException) {
        AuthTransport.fail("CLIENT_UI_UNAVAILABLE")
    }

    fun control(pid: Int, switchAccount: Boolean): Boolean = try {
        automation.call(Duration.ofSeconds(140)) {
            val client = Client(pid, this)
            if (switchAccount) client.logout()
            client.login()
        }
    } catch (_: TimeoutException) {
        AuthTransport.fail("CLIENT_LOGIN_TIMEOUT")
    }

    private data class Windows(val main: HWND?, val login: HWND?)

    private fun invoke(element: UiAutomation.Session.Element?) {
        if (element == null) AuthTransport.fail("CLIENT_CONTROL_NOT_FOUND")
        if (element.number(UiIntPropertyEnum.IS_ENABLED) == 0) AuthTransport.fail("CLIENT_CONTROL_DISABLED")
        element.invoke()
    }

    private fun <T> waitFor(milliseconds: Long, interval: Long = 100, read: () -> T?): T? {
        val deadline = System.nanoTime() + milliseconds * 1_000_000
        do {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            read()?.let { return it }
            Thread.sleep(interval)
        } while (System.nanoTime() < deadline)
        return null
    }

    private fun withLoginForm(
        root: UiAutomation.Session.Element,
        action: (UiAutomation.Session.Element, UiAutomation.Session.Element) -> Boolean = { _, _ -> true },
    ): Boolean {
        val checkbox = root.find(UiStringPropertyEnum.AUTOMATION_ID, "legalAcceptance", UiControlTypeEnum.CHECK_BOX)
            ?: return false
        return checkbox.use {
            val button = root.find(UiStringPropertyEnum.AUTOMATION_ID, "ntes", UiControlTypeEnum.BUTTON)
                ?: return false
            button.use { action(checkbox, button) }
        }
    }

    internal fun loginState(root: UiAutomation.Session.Element): ClientAccountStateEnum {
        root.find(UiStringPropertyEnum.NAME, "取消", UiControlTypeEnum.HYPERLINK)?.use {
            return ClientAccountStateEnum.LOGIN
        }
        return if (withLoginForm(root)) ClientAccountStateEnum.LOGIN else ClientAccountStateEnum.NOT_READY
    }

    internal fun submitLogin(root: UiAutomation.Session.Element): Boolean {
        root.find(UiStringPropertyEnum.NAME, "取消", UiControlTypeEnum.HYPERLINK)?.use {
            invoke(it)
            return false
        }
        return withLoginForm(root) { checkbox, button ->
            if (checkbox.toggleState() == UiToggleStateEnum.OFF) {
                if (checkbox.number(UiIntPropertyEnum.IS_ENABLED) == 0) return@withLoginForm false
                checkbox.toggle()
            }
            if (waitFor(3000, 50) { true.takeIf { checkbox.toggleState() == UiToggleStateEnum.ON } } == null)
                AuthTransport.fail("CLIENT_AGREEMENT_FAILED")
            if (button.number(UiIntPropertyEnum.IS_ENABLED) == 0) return@withLoginForm false
            invoke(button)
            true
        }
    }

    private class Client(private val pid: Int, private val ui: UiAutomation.Session) {
        private val identity = AuthProcesses.identity(pid)
        private val user = User32.INSTANCE

        private fun windows(): Windows {
            if (AuthProcesses.identity(pid) != identity) AuthTransport.fail("CLIENT_PROCESS_CHANGED")
            var main: HWND? = null
            var login: HWND? = null
            user.EnumWindows({ window, _ ->
                val owner = IntByReference()
                user.GetWindowThreadProcessId(window, owner)
                if (owner.value == pid && user.IsWindowVisible(window)) {
                    val name = CharArray(128)
                    user.GetClassName(window, name, name.size)
                    when (Native.toString(name)) {
                        "Chrome_WidgetWin_0" -> main = window
                        "Qt5151QWindowIcon" -> {
                            val title = CharArray(128)
                            user.GetWindowText(window, title, title.size)
                            if (Native.toString(title) in setOf("战网登录", "战网")) login = window
                        }
                    }
                }
                true
            }, null)
            return Windows(main, login)
        }

        private fun foreground(window: HWND) {
            if (User32ExDll.INSTANCE.IsIconic(window)) user.ShowWindow(window, WinUser.SW_RESTORE)
//            user.SetForegroundWindow(window)
        }

        private fun loggedIn(window: HWND): Boolean = ui.root(window).use { root ->
            root.find(UiStringPropertyEnum.NAME, "战网菜单", UiControlTypeEnum.MENU_ITEM)?.use { true } ?: false
        }

        fun logout() {
            val windows = windows()
            if (windows.login != null) return
            val window = windows.main ?: AuthTransport.fail("CLIENT_WINDOW_NOT_READY")
            foreground(window)
            val item = ui.root(window).use { root ->
                root.find(UiStringPropertyEnum.NAME, "登出", UiControlTypeEnum.MENU_ITEM) ?: run {
                    root.find(UiStringPropertyEnum.NAME, "战网菜单", UiControlTypeEnum.MENU_ITEM).use(::invoke)
                    waitFor(5000) {
                        ui.root(window).use { it.find(UiStringPropertyEnum.NAME, "登出", UiControlTypeEnum.MENU_ITEM) }
                    }
                }
            }
            item.use(::invoke)
            if (waitFor(20000) { windows().login } == null) AuthTransport.fail("CLIENT_LOGOUT_TIMEOUT")
        }

        fun login(): Boolean =
            waitFor(15000) {
                val current = windows()
                val login = current.login
                if (login == null) return@waitFor false.takeIf { current.main?.let(::loggedIn) == true }
                foreground(login)
                ui.root(login).use(::submitLogin).takeIf { it }
            } ?: AuthTransport.fail("CLIENT_WINDOW_NOT_READY")

        fun identity(includeBattleTag: Boolean): ClientAccount {
            val windows = windows()
            if (windows.login != null) {
                val state = ui.root(windows.login).use(::loginState)
                return ClientAccount(state)
            }
            val window = windows.main ?: return ClientAccount(ClientAccountStateEnum.NOT_READY)
            val minimized = User32ExDll.INSTANCE.IsIconic(window)
            if (minimized) user.ShowWindow(window, WinUser.SW_RESTORE)
            try {
                if (!loggedIn(window)) return ClientAccount(ClientAccountStateEnum.NOT_READY)
                return ui.root(window).use { root ->
                    val header = root.findRaw(UiStringPropertyEnum.AUTOMATION_ID, "user-header-dropdown-menu", 500)
                        ?: AuthTransport.fail("CLIENT_IDENTITY_UNAVAILABLE")
                    header.use {
                        val button = header.navigate(UiDirectionEnum.FIRST_CHILD)
                            ?: AuthTransport.fail("CLIENT_IDENTITY_UNAVAILABLE")
                        button.use {
                            if (button.number(UiIntPropertyEnum.CONTROL_TYPE) != UiControlTypeEnum.MENU_ITEM.id)
                                AuthTransport.fail("CLIENT_IDENTITY_UNAVAILABLE")
                            var region = readRegion(header)
                            val opened = region == null && header.findRaw(
                                UiStringPropertyEnum.AUTOMATION_ID, "copy-battletag", 100
                            )?.use { true } != true
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            if (opened) invoke(button)
                            val battleTag: String?
                            try {
                                if (region == null) region = waitFor(3000, 50) { readRegion(header) }
                                battleTag = if (includeBattleTag) readBattleTag(header) else null
                            } finally {
                                if (opened) invoke(button)
                            }
                            val after = windows()
                            if (after.login != null || after.main?.let(::loggedIn) != true)
                                AuthTransport.fail("CLIENT_IDENTITY_UNAVAILABLE")
                            ClientAccount(ClientAccountStateEnum.LOGGED_IN, region = region, battleTag = battleTag)
                        }
                    }
                }
            } finally {
                if (minimized) user.ShowWindow(window, WinUser.SW_MINIMIZE)
            }
        }

        private fun readRegion(header: UiAutomation.Session.Element): String? =
            header.findRaw(500) {
                number(UiIntPropertyEnum.CONTROL_TYPE) == UiControlTypeEnum.TEXT.id &&
                        text(UiStringPropertyEnum.NAME).trim() == "已连接至：中国"
            }?.use { "CN" }

        private fun readBattleTag(header: UiAutomation.Session.Element): String? {
            val copy = header.findRaw(UiStringPropertyEnum.AUTOMATION_ID, "copy-battletag", 100) ?: return null
            var name = ""
            var suffix = ""
            copy.use {
                copy.navigate(UiDirectionEnum.PARENT)?.use { container ->
                    var child = container.navigate(UiDirectionEnum.FIRST_CHILD)
                    while (child != null) {
                        child = child.use { current ->
                            if (current.number(UiIntPropertyEnum.CONTROL_TYPE) == UiControlTypeEnum.TEXT.id) {
                                val value = current.text(UiStringPropertyEnum.NAME).trim()
                                when {
                                    value.matches(Regex("#[0-9]+")) -> suffix = value
                                    value == "已连接至：中国" -> Unit
                                    name.isEmpty() -> name = value
                                }
                            }
                            current.navigate(UiDirectionEnum.NEXT_SIBLING)
                        }
                    }
                }
            }
            return (name + suffix).takeIf { name.isNotEmpty() && suffix.isNotEmpty() }
        }
    }
}
