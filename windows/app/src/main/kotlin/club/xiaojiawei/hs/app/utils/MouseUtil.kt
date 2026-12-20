package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.config.DRIVER_LOCK
import club.xiaojiawei.hs.app.dll.MouseGesture
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.plugin.GameInputReadiness
import club.xiaojiawei.hs.app.plugin.NativeDesktopInput
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.ScriptStatus
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import java.awt.Point

/**
 * 鼠标工具类
 * @author 肖嘉威
 * @date 2022/11/24 11:18
 */
object MouseUtil {

    var mouseMovePauseStep: Int = ConfigUtil.getInt(ConfigEnum.PAUSE_STEP)

    private class Position(val window: HWND?, val mode: Int, val point: Point)

    @Volatile
    private var previous: Position? = null

    private fun previousPoint(hwnd: HWND?, mode: Int): Point? =
        previous?.takeIf { it.window == hwnd && it.mode == mode }?.point

    internal fun invalidateMessagePosition() {
        previous = null
    }

    private fun validatePoint(point: Point?): Boolean =
        point?.let {
            it.x != -1 && it.y != -1
        } == true

    private fun mouse(
        hwnd: HWND?, mode: Int, target: NavigationInputPolicy.TargetEnum = NavigationInputPolicy.TargetEnum.GAME_LOBBY,
        checkCancelled: () -> Unit = {},
    ): MouseGesture {
        val window = requireNotNull(hwnd)
        val rect = checkNotNull(ScriptStatus.readGameRect(window)) { "窗口没有有效的客户区" }
        return MouseGesture(window, mode, mouseMovePauseStep, rect.right - rect.left, rect.bottom - rect.top) {
            checkCancelled()
            check(validateEnv(window, target)) { "鼠标输入目标已改变" }
        }
    }

    private fun Point.input() = ProjectedInput(PixelPoint(x, y))

    private fun moveTo(destination: ProjectedInput, hwnd: HWND?, mode: Int, mouse: MouseGesture) {
        val pos = Point(destination.point.x, destination.point.y)
        val start = previousPoint(hwnd, mode) ?: if (mode == MouseControlModeEnum.MESSAGE.code) pos
        else NativeDesktopInput.clientCursor(requireNotNull(hwnd)).let { Point(it.x, it.y) }
        previous = null
        mouse.move(PixelPoint(start.x, start.y), destination)
        previous = Position(hwnd, mode, pos)
    }

    fun leftButtonClick(hwnd: HWND?) {
        val mode = ConfigExUtil.getMouseControlMode().code
        previousPoint(hwnd, mode)?.let { leftButtonClick(it, hwnd, mode) }
    }

    internal fun gameInputRect(
        hwnd: HWND,
        target: NavigationInputPolicy.TargetEnum = NavigationInputPolicy.TargetEnum.GAME_LOBBY
    ): RECT? {
        if (!validateEnv(hwnd, target)) return null
        if (User32ExDll.INSTANCE.IsIconic(hwnd)) prepareMouseWindow(hwnd, ConfigExUtil.getMouseControlMode().code)
        return ScriptStatus.readGameRect(hwnd)
    }

    fun leftButtonClick(
        pos: Point,
        hwnd: HWND?,
        mouseMode: Int = ConfigExUtil.getMouseControlMode().code,
    ) {
        leftButtonClick(pos.input(), hwnd, mouseMode, NavigationInputPolicy.TargetEnum.GAME_LOBBY)
    }

    /** Explicit launcher path: it can run before a game screen exists, only for the current Battle.net window. */
    fun leftPlatformButtonClick(pos: Point, hwnd: HWND?, mouseMode: Int) {
        leftButtonClick(pos.input(), hwnd, mouseMode, NavigationInputPolicy.TargetEnum.PLATFORM_LAUNCHER)
    }

    /**
     * 点击已由视觉确认的离线重连按钮，返回是否已发送点击。
     */
    internal fun leftReconnectButtonClick(pos: ProjectedInput, hwnd: HWND?, checkCurrent: () -> Unit = {}): Boolean =
        leftButtonClick(
            pos,
            hwnd,
            ConfigExUtil.getMouseControlMode().code,
            NavigationInputPolicy.TargetEnum.GAME_RECONNECT,
            checkCurrent,
        )

    internal fun leftPageButtonClick(pos: ProjectedInput, hwnd: HWND, checkCancelled: () -> Unit): Boolean =
        leftButtonClick(pos, hwnd, ConfigExUtil.getMouseControlMode().code, NavigationInputPolicy.TargetEnum.GAME_LOBBY, checkCancelled)

    private fun leftButtonClick(
        destination: ProjectedInput,
        hwnd: HWND?,
        mouseMode: Int,
        target: NavigationInputPolicy.TargetEnum,
        checkCancelled: () -> Unit = {},
    ): Boolean {
        if (!validateEnv(hwnd, target)) return false
        val pos = Point(destination.point.x, destination.point.y)
        val responseGeneration =
            if (target == NavigationInputPolicy.TargetEnum.PLATFORM_LAUNCHER || ScriptStatus.testMode)
                null else GameInputReadiness.shared.generation
        if (validatePoint(pos)) {
            DRIVER_LOCK.lock()
            try {
                if (!WorkRuleListener.working && !ScriptStatus.testMode) return false
                if (!validateEnv(hwnd, target)) return false

                val input = mouse(hwnd, mouseMode, target, checkCancelled)
                if (previousPoint(hwnd, mouseMode) != pos) {
                    prepareMouseWindow(hwnd, mouseMode)
                    if (!validateEnv(hwnd, target)) return false
                    moveTo(destination, hwnd, mouseMode, input)
                    input.beforeClick()
                }
                if (!validateEnv(hwnd, target)) return false
                prepareMouseWindow(hwnd, mouseMode)
                if (!validateEnv(hwnd, target)) return false
                if (responseGeneration != null && GameInputReadiness.shared.generation != responseGeneration) return false
                checkCancelled()
                input.click(destination.point)
                previous = Position(hwnd, mouseMode, pos)
                return true
            } finally {
                DRIVER_LOCK.unlock()
            }
        }
        return false
    }

    fun rightButtonClick(hwnd: HWND?) {
        val mode = ConfigExUtil.getMouseControlMode().code
        previousPoint(hwnd, mode)?.let { rightButtonClick(it, hwnd, mode) }
    }

    fun rightButtonClick(
        pos: Point,
        hwnd: HWND?,
        mouseMode: Int = ConfigExUtil.getMouseControlMode().code,
    ) {
        if (!validateEnv(hwnd) || Mode.currMode !== ModeEnum.GAMEPLAY) return
        val responseGeneration = if (ScriptStatus.testMode) null else GameInputReadiness.shared.generation

        if (validatePoint(pos)) {
            DRIVER_LOCK.lock()
            try {
                if ((!WorkRuleListener.working || Mode.currMode !== ModeEnum.GAMEPLAY) && !ScriptStatus.testMode) return
                if (!validateEnv(hwnd)) return

                val input = mouse(hwnd, mouseMode)
                if (previousPoint(hwnd, mouseMode) != pos) {
                    prepareMouseWindow(hwnd, mouseMode)
                    if (!validateEnv(hwnd)) return
                    moveTo(pos.input(), hwnd, mouseMode, input)
                    input.beforeClick()
                }
                if (!validateEnv(hwnd)) return
                prepareMouseWindow(hwnd, mouseMode)
                if (!validateEnv(hwnd)) return
                if (responseGeneration != null && GameInputReadiness.shared.generation != responseGeneration) return
                input.click(PixelPoint(pos.x, pos.y), right = true)
                previous = Position(hwnd, mouseMode, Point(pos))
            } finally {
                DRIVER_LOCK.unlock()
            }
        }
    }

    fun moveMouseByHuman(
        endPos: Point,
        hwnd: HWND?,
    ) {
        moveMouseByHuman(null, endPos, hwnd)
    }

    private fun validateEnv(
        hwnd: HWND?,
        target: NavigationInputPolicy.TargetEnum = NavigationInputPolicy.TargetEnum.GAME_LOBBY
    ): Boolean {
        if (ScriptStatus.testMode) return true
        hwnd ?: return false
        if (target != NavigationInputPolicy.TargetEnum.PLATFORM_LAUNCHER && !GameInputReadiness.shared.isReady) return false
        val currentWindow = when (target) {
            NavigationInputPolicy.TargetEnum.GAME_LOBBY,
            NavigationInputPolicy.TargetEnum.GAME_RECONNECT -> hwnd == ScriptStatus.gameHWND

            NavigationInputPolicy.TargetEnum.PLATFORM_LAUNCHER -> hwnd == ScriptStatus.platformHWND
        }
        return NavigationInputPolicy.allows(
            target, Mode.currMode, Mode.nextMode, WorkRuleListener.working,
            ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE), currentWindow
        )
    }

    /**
     * 鼠标移动
     */
    fun moveMouseByHuman(
        startPos: Point?,
        endPos: Point,
        hwnd: HWND?,
        mouseMode: Int = ConfigExUtil.getMouseControlMode().code,
    ) {
        if (!validateEnv(hwnd)) return

        DRIVER_LOCK.lock()
        try {
            if (!WorkRuleListener.working && !ScriptStatus.testMode) return
            if (!validateEnv(hwnd)) return

            val input = mouse(hwnd, mouseMode)
            fun moveSegment(point: Point): Boolean {
                if (!validateEnv(hwnd)) return false
                if (previousPoint(hwnd, mouseMode) == point) return true
                prepareMouseWindow(hwnd, mouseMode)
                if (!validateEnv(hwnd)) return false
                moveTo(point.input(), hwnd, mouseMode, input)
                return true
            }
            if (startPos != null && validatePoint(startPos)) {
                if (!moveSegment(startPos)) return
                if (validatePoint(endPos)) input.beforeClick()
            }
            if (validatePoint(endPos)) moveSegment(endPos)
        } finally {
            DRIVER_LOCK.unlock()
        }
    }
}
