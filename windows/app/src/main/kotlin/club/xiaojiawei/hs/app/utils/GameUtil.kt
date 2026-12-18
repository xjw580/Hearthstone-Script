package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.runtime.visual.PageControls

import club.xiaojiawei.hs.runtime.ActionResult

import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.GAME_LOG_DIR
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.GAME_US_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_LOGIN_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_US_NAME
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.dll.height
import club.xiaojiawei.hs.app.dll.width
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.ProgramPermissionEnum
import club.xiaojiawei.hs.app.plugin.DesktopGameLayout
import club.xiaojiawei.hs.app.plugin.DesktopRequestService
import club.xiaojiawei.hs.app.service.DisplayGameRectPosService
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardModelEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardRowEnum
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import club.xiaojiawei.hs.runtime.TournamentLobbyPreparation
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.ScriptStatus

import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.platform.win32.WinUser.SWP_NOMOVE
import com.sun.jna.platform.win32.WinUser.SWP_NOZORDER
import java.awt.Point
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.nio.file.Path
import java.util.*
import kotlin.math.roundToInt


/**
 * 游戏工具类
 * @author 肖嘉威
 * @date 2022/11/27 1:42
 */
object GameUtil {

    private val GAME_CLASS_NAME_W by lazy { WString("UnityWndClass") }

    /**
     * 谢谢表情
     */
    fun sendThankEmoji() {
        log.info { "发送谢谢表情" }
        sendEmote(EmoteEnum.THANKS)
    }

    /**
     * 问候表情
     */
    fun sendGreetEmoji() {
        log.info { "发送问候表情" }
        sendEmote(EmoteEnum.GREET)
    }

    /**
     * 失误表情
     */
    fun sendErrorEmoji() {
        log.info { "发送失误表情" }
        sendEmote(EmoteEnum.ERROR)
    }

    private fun sendEmote(emote: EmoteEnum) {
        val result = DesktopRequestService.requests.sendEmote(emote).completion.toCompletableFuture().join()
        if (result.status !in setOf(ActionResult.StatusEnum.CONFIRMED, ActionResult.StatusEnum.EXECUTED))
            throw IllegalStateException(result.detail)
    }

    /**
     * 左击套牌位置
     */
    fun lClickDeckPos(position: Int) {
        log.info { "点击套牌位置：$position" }
        leftPageButtonClick(TournamentLobbyPreparation.deckControl(position)) {}
        SystemUtil.delayTiny()
    }

    /**
     * 按当前截图视口投影我方随从原画。
     */
    fun getMyPlayCardRect(index: Int, size: Int, width: Int, height: Int): GameRect {
        val artwork = DesktopGameLayout.locator(width, height, VisualLayoutEnum.LARGE_SCREEN)
            ?.boardCard(BoardRowEnum.FRIENDLY, index, size, BoardModelEnum.MINION)?.artwork?.bounds
            ?: throw IllegalStateException("无法定位我方随从原画：${index + 1}/$size")
        return GameRect(CoordinateTransform.viewport(width, height).normalize(artwork))
    }

    internal fun leftPageButtonClick(control: PageControlRef, checkCancelled: () -> Unit): Point? =
        leftPageButtonClick(control, true, checkCancelled)

    internal fun leftPageButtonClick(
        control: PageControlRef,
        cancelSelection: Boolean,
        checkCancelled: () -> Unit
    ): Point? =
        leftPageButtonClick(cancelSelection, checkCancelled) { width, height ->
            val screen = Mode.requestScreen().shared()
            if (screen.pending != null) throw GameResponseUnavailable("页面正在切换：${control.id}")
            projectedPageInput(control, ModeNavigation.current(screen), width, height)
        }

    internal fun requirePageControls(controls: List<PageControlRef>, source: GamePageEnum) {
        val bounds = ScriptStatus.gameHWND?.let { MouseUtil.gameInputRect(it) }
            ?: throw GameResponseUnavailable("无法取得游戏窗口，无法定位页面控件：${controls.joinToString { it.id }}")
        val locator = DesktopGameLayout.locator(bounds.width(), bounds.height(), VisualLayoutEnum.LARGE_SCREEN)
        controls.forEach { ModeNavigation.requireControl(locator, it, source) }
    }

    private fun projectedPageInput(control: PageControlRef, source: GamePageEnum?, width: Int, height: Int) =
        ModeNavigation.requireInput(
            DesktopGameLayout.locator(width, height, VisualLayoutEnum.LARGE_SCREEN), control, source,
        )

    internal fun leftPagePixelClick(
        target: ProjectedInput,
        width: Int,
        height: Int,
        checkCancelled: () -> Unit
    ): Point? =
        leftPageButtonClick(false, checkCancelled) { currentWidth, currentHeight ->
            if (currentWidth != width || currentHeight != height) throw CancellationException("游戏视口已改变")
            target
        }

    private fun leftPageButtonClick(
        cancelSelection: Boolean, checkCancelled: () -> Unit, locate: (Int, Int) -> ProjectedInput,
    ): Point? {
        checkCancelled()
        val window = ScriptStatus.gameHWND ?: return null
        val bounds = MouseUtil.gameInputRect(window) ?: return null
        val target = locate(bounds.width(), bounds.height()).sampleClick(bounds.width(), bounds.height())
        val point = Point(target.point.x, target.point.y)
        if (cancelSelection) {
            MouseUtil.rightButtonClick(window)
            SystemUtil.delayTiny()
        }
        checkCancelled()
        DisplayGameRectPosService.show(bounds.width(), bounds.height(), target.bounds)
        val sent = MouseUtil.leftPageButtonClick(point, window) {
            checkCancelled()
            checkViewport(window, bounds)
        }
        if (!sent) return null
        return point
    }

    private fun checkViewport(window: WinDef.HWND, bounds: WinDef.RECT) {
        val current = ScriptStatus.readGameRect(window)
        if (current == null || current.width() != bounds.width() || current.height() != bounds.height())
            throw GameResponseUnavailable("点击前游戏视口已改变")
    }

    fun leftButtonClick(point: Point) = MouseUtil.leftButtonClick(point, ScriptStatus.gameHWND)

    fun rightButtonClick(point: Point) = MouseUtil.rightButtonClick(point, ScriptStatus.gameHWND)

    fun moveMouse(
        startPos: Point?,
        endPos: Point,
    ) = MouseUtil.moveMouseByHuman(startPos, endPos, ScriptStatus.gameHWND)

    fun moveMouse(endPos: Point) = MouseUtil.moveMouseByHuman(endPos, ScriptStatus.gameHWND)

    /**
     * 如果战网不在运行则相当于启动战网，如果战网已经运行则为启动炉石
     */
    @Suppress("DEPRECATION")
    fun launchPlatformAndGame() {
        try {
            val platformPath = ConfigUtil.getString(ConfigEnum.PLATFORM_PATH)
            if (platformPath.isBlank()) {
                log.error { PLATFORM_CN_NAME + "路径为空" }
                return
            }
            if (ConfigUtil.getBoolean(ConfigEnum.PREVENT_ADMIN_LAUNCH_GAME)) {
                CSystemDll.launchAsNormalUser(
                    platformPath, listOf(
                        """--exec="launch WTCG""""
                    )
                )
            } else {
                val command = """"$platformPath" --exec="launch WTCG""""
                Runtime.getRuntime().exec(command)
            }
        } catch (e: IOException) {
            log.error(e) { "启动${PLATFORM_CN_NAME}及${GAME_CN_NAME}异常" }
        }
    }

    @Suppress("DEPRECATION")
    fun launchPlatform() {
        try {
            val path = ConfigUtil.getString(ConfigEnum.PLATFORM_PATH)
            if (ConfigUtil.getBoolean(ConfigEnum.PREVENT_ADMIN_LAUNCH_GAME)) {
                CSystemDll.launchAsNormalUser(path)
            } else {
                Runtime.getRuntime().exec("\"$path\"")
            }
        } catch (e: IOException) {
            log.error(e) { "启动${PLATFORM_CN_NAME}异常" }
        }
    }

    /**
     * 点击设置按钮
     */
    fun lClickSettings() {
        leftPageButtonClick(PageControls.Common.SETTINGS, false) {}
    }

    fun cancelAction() = MouseUtil.rightButtonClick(ScriptStatus.gameHWND)

    fun reconnectAction() {
        reconnectAction(PageControls.Connection.RECONNECT)
    }

    internal fun reconnectAction(control: PageControlRef, checkCurrent: () -> Unit = {}): Boolean =
        reconnectAction(checkCurrent) { width, height ->
            projectedPageInput(control, null, width, height)
        }

    internal fun reconnectAction(target: ProjectedInput, width: Int, height: Int, checkCurrent: () -> Unit): Boolean =
        reconnectAction(checkCurrent) { currentWidth, currentHeight ->
            if (currentWidth != width || currentHeight != height) throw CancellationException("重连时游戏视口已改变")
            target
        }

    private fun reconnectAction(checkCurrent: () -> Unit, locate: (Int, Int) -> ProjectedInput): Boolean {
        val window = ScriptStatus.gameHWND ?: return false
        val bounds = MouseUtil.gameInputRect(window, NavigationInputPolicy.TargetEnum.GAME_RECONNECT) ?: return false
        val target = locate(bounds.width(), bounds.height()).sampleClick(bounds.width(), bounds.height())
        checkCurrent()
        DisplayGameRectPosService.show(bounds.width(), bounds.height(), target.bounds)
        return MouseUtil.leftReconnectButtonClick(Point(target.point.x, target.point.y), window) {
            checkCurrent()
            checkViewport(window, bounds)
        }
    }

    fun hidePlatformWindow() {
        val platformHWND = findPlatformHWND()
        if (platformHWND != null && !User32.INSTANCE.ShowWindow(platformHWND, WinUser.SW_MINIMIZE)) {
            log.warn { "最小化${PLATFORM_CN_NAME}窗口异常，错误代码：" + Kernel32.INSTANCE.GetLastError() }
        }
    }

    fun isAliveOfGame(): Boolean = CSystemDll.INSTANCE.isProcessRunning(GAME_PROGRAM_NAME)

    fun isAliveOfPlatform(): Boolean = CSystemDll.INSTANCE.isProcessRunning(PLATFORM_PROGRAM_NAME)


    fun getGameProgramPermission(): ProgramPermissionEnum {
        if (!isAliveOfGame()) return ProgramPermissionEnum.NOT_RUNNING
        return if (CSystemDll.isProcessElevated(GAME_PROGRAM_NAME)) ProgramPermissionEnum.ADMINISTRATION else ProgramPermissionEnum.NORMAL
    }

    fun getPlatformProgramPermission(): ProgramPermissionEnum {
        if (!isAliveOfPlatform()) return ProgramPermissionEnum.NOT_RUNNING
        return if (CSystemDll.isProcessElevated(PLATFORM_PROGRAM_NAME)) ProgramPermissionEnum.ADMINISTRATION else ProgramPermissionEnum.NORMAL
    }

    fun findGameHWND(): WinDef.HWND? {
        val hwnd =
            (SystemUtil.findHWND("UnityWndClass", GAME_CN_NAME) ?: SystemUtil.findHWND("UnityWndClass", GAME_US_NAME)
            ?: CSystemDll.INSTANCE.findWindowsByProcessName(GAME_PROGRAM_NAME)) ?: SystemUtil.findHWND(
                null,
                GAME_CN_NAME
            ) ?: SystemUtil.findHWND(null, GAME_US_NAME)
        return hwnd
    }

    fun findPlatformHWND(): WinDef.HWND? = SystemUtil.findHWND("Chrome_WidgetWin_0", PLATFORM_CN_NAME) ?: let {
        SystemUtil.findHWND(
            "Chrome_WidgetWin_0",
            PLATFORM_US_NAME
        )
    }

    fun findLoginPlatformHWND(): WinDef.HWND? = SystemUtil.findHWND("Qt5151QWindowIcon", PLATFORM_LOGIN_CN_NAME)

    /**
     * 更新游戏窗口信息
     */
    fun updateGameRect(gameHWND: WinDef.HWND? = ScriptStatus.gameHWND) {
        ScriptStatus.readGameRect(gameHWND)
    }

    fun legalizationGameWindowSize(newHeight: Int, gameHWND: WinDef.HWND? = ScriptStatus.gameHWND) {
        if (gameHWND == null || User32ExDll.INSTANCE.IsIconic(gameHWND)) return
        val client = ScriptStatus.readGameRect(gameHWND) ?: return
        val window = WinDef.RECT()
        if (!User32.INSTANCE.GetWindowRect(gameHWND, window)) return
        val clientHeight = newHeight - (window.height() - client.height())
        if (clientHeight <= 0) return
        val clientWidth = (clientHeight.toDouble() * client.width() / client.height()).roundToInt()
        val newWidth = clientWidth + (window.width() - client.width())
        log.info { "newWidth:$newWidth , newHeight:$newHeight" }
        User32.INSTANCE.SetWindowPos(
            gameHWND,
            null,
            0,
            0,
            newWidth,
            newHeight,
            SWP_NOMOVE or SWP_NOZORDER or WinUser.SWP_NOACTIVATE
        )
    }

    /**
     * 通过此方式停止的游戏，screen.log监听器可能无法监测到游戏被关闭
     */
    fun killGame(sync: Boolean = false) {
        val exec = {
            if (isAliveOfGame()) {
                runCatching {
                    for (i in 0 until 2) {
                        CSystemDll.INSTANCE.quitWindow(ScriptStatus.gameHWND)
                        SystemUtil.delay(2000)
                        if (!isAliveOfGame()) return@runCatching
                    }
                    for (i in 0 until 2) {
                        CSystemDll.INSTANCE.killProcessByName(GAME_PROGRAM_NAME)
                        SystemUtil.delay(2000)
                        if (!isAliveOfGame()) return@runCatching
                    }
                }.onSuccess {
                    if (isAliveOfGame()) {
                        log.error { "${GAME_CN_NAME}关闭失败" }
                    } else {
                        log.info { "${GAME_CN_NAME}已关闭" }
                    }
                }.onFailure {
                    log.error(it) { "关闭${GAME_CN_NAME}异常" }
                }
            } else {
                log.info { "${GAME_CN_NAME}不在运行" }
            }
        }
        if (sync) {
            exec()
        } else {
            exec.goWithResult()
        }
    }

    fun killPlatform() {
        val platformHWND: WinDef.HWND? = findPlatformHWND()
        val loginPlatformHWND: WinDef.HWND? = findLoginPlatformHWND()
        if (platformHWND != null || loginPlatformHWND != null) {
            CSystemDll.INSTANCE.quitWindow(platformHWND)
            CSystemDll.INSTANCE.quitWindow(loginPlatformHWND)
            log.info { "${PLATFORM_CN_NAME}已关闭" }
        } else {
            log.info { "${PLATFORM_CN_NAME}不在运行" }
        }
    }

    fun killLoginPlatform() {
        val loginPlatformHWND: WinDef.HWND? = findLoginPlatformHWND()
        if (loginPlatformHWND == null) {
            log.info { "${PLATFORM_LOGIN_CN_NAME}不在运行" }
        } else {
            CSystemDll.INSTANCE.quitWindow(loginPlatformHWND)
            log.info { "${PLATFORM_LOGIN_CN_NAME}已关闭" }
        }
    }

    /**
     * 获取游戏最新日志目录
     */
    fun getLatestLogDir(): File? {
        val files: Array<File> = getAllLogDir()
        Arrays.sort(files, Comparator.comparing { obj: File -> obj.name })
        return files.lastOrNull()
    }

    /**
     * 获取游戏所有日志目录
     */
    fun getAllLogDir(): Array<File> {
        val gameLogDir = Path.of(ConfigUtil.getString(ConfigEnum.GAME_PATH), GAME_LOG_DIR).toFile()
        return if (gameLogDir.exists() && gameLogDir.isDirectory) gameLogDir.listFiles() ?: arrayOf() else arrayOf()
    }

}
