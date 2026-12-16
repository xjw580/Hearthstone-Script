package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.go
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinDef.HWND
import javafx.beans.property.ObjectProperty
import javafx.beans.property.ReadOnlyObjectProperty
import javafx.beans.property.ReadOnlyObjectWrapper

/**
 * @author 肖嘉威
 * @date 2025/4/3 14:25
 */
object ScriptStatus {

    /**
     * 仅供测试使用
     */
    var testMode = false

    /**
     * aot模式
     */
    var aotMode = false

    var fileLogLevel = ConfigExUtil.getFileLogLevel().toInt()

    var programArgs: List<String> = emptyList()

    /**
     * 炉石安装路径是否有效
     */
    var isValidGameInstallPath = true

    /**
     * 战网程序路径是否有效
     */
    var isValidPlatformProgramPath = true

    /**
     * 使用哪种模式读取游戏日志
     */
    var gameLogMode: GameLogModeEnum = GameLogModeEnum.DISK

    private val gameHWNDInner = ReadOnlyObjectWrapper<HWND?>(null).apply {
        addListener { _, previous, current ->
            if (previous != current) synchronized(this@ScriptStatus) { measuredWindow = null }
        }
    }

    /**
     * 游戏窗口句柄
     */
    var gameHWND: HWND?
        set(value) = gameHWNDInner.set(value)
        get() {
            var hWND = gameHWNDInner.get()
            if (!User32.INSTANCE.IsWindow(hWND) && !PauseStatus.isPause) {
                if (hWND != null) {
                    log.info { "${GAME_CN_NAME}窗口句柄已经失效，尝试更新句柄" }
                }
                hWND = GameUtil.findGameHWND()
                go {
                    gameHWNDInner.set(hWND)
                }
            }
            return hWND
        }

    fun gameHWNDReadOnlyProperty(): ReadOnlyObjectProperty<HWND?> = gameHWNDInner.readOnlyProperty

    fun gameHWNDProperty(): ObjectProperty<HWND?> = gameHWNDInner

    private val platformHWNDInner = ReadOnlyObjectWrapper<HWND?>(null)

    /**
     * 战网窗口句柄
     */
    var platformHWND: HWND?
        set(value) = platformHWNDInner.set(value)
        get() {
            var hWND = platformHWNDInner.get()
            if (!User32.INSTANCE.IsWindow(hWND) && !PauseStatus.isPause) {
                if (hWND != null) {
                    log.info { "${PLATFORM_CN_NAME}窗口句柄已经失效，尝试更新句柄" }
                }
                hWND = GameUtil.findPlatformHWND()
                go {
                    platformHWNDInner.set(hWND)
                }
            }
            return hWND
        }

    fun platformHWNDReadOnlyProperty(): ReadOnlyObjectProperty<HWND?> = platformHWNDInner.readOnlyProperty

    fun platformHWNDProperty(): ObjectProperty<HWND?> = platformHWNDInner

    /**
     * 游戏窗口信息
     */
    val GAME_RECT: WinDef.RECT
        get() = checkNotNull(readGameRect(gameHWND)) { "游戏窗口没有有效的客户区尺寸" }

    private var measuredWindow: HWND? = null
    private var measuredWidth = 0
    private var measuredHeight = 0

    @Synchronized
    internal fun readGameRect(window: HWND?): WinDef.RECT? {
        if (window == null || !User32.INSTANCE.IsWindow(window)) {
            measuredWindow = null
            return null
        }
        if (User32ExDll.INSTANCE.IsIconic(window) && measuredWindow == window) {
            return WinDef.RECT().apply { right = measuredWidth; bottom = measuredHeight }
        }
        measuredWindow = null
        val rect = WinDef.RECT()
        if (!User32.INSTANCE.GetClientRect(window, rect) || rect.right <= 0 || rect.bottom <= 0) return null
        rememberGameRect(window, rect)
        return rect
    }

    @Synchronized
    internal fun rememberGameRect(window: HWND, rect: WinDef.RECT) {
        measuredWidth = rect.right
        measuredHeight = rect.bottom
        measuredWindow = window
    }

    var maxLogSizeKB: Int = ConfigUtil.getInt(ConfigEnum.GAME_LOG_LIMIT)

    var maxLogSizeB: Int = maxLogSizeKB * 1024

    fun reloadLogSize(newMaxLogSizeKB: Int = ConfigUtil.getInt(ConfigEnum.GAME_LOG_LIMIT)) {
        maxLogSizeKB = newMaxLogSizeKB
        maxLogSizeB = maxLogSizeKB * 1024
    }
}
