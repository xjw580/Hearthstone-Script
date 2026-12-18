package club.xiaojiawei.hs.app

import club.xiaojiawei.config.JavaFXUIThreadPoolConfig
import club.xiaojiawei.hs.app.auth.AuthErrorCodeEnum
import club.xiaojiawei.hs.app.auth.AuthEvent
import club.xiaojiawei.hs.app.auth.AuthEventKindEnum
import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.auth.OperationStatusEnum
import club.xiaojiawei.hs.app.config.InitializerConfig
import club.xiaojiawei.hs.app.config.ShutdownHookConfig
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.config.submitExtra
import club.xiaojiawei.hs.app.consts.AOT_FILE_PATH
import club.xiaojiawei.hs.app.consts.ARG_AOT
import club.xiaojiawei.hs.app.consts.ARG_PAGE
import club.xiaojiawei.hs.app.consts.ARG_PAUSE
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.PROTECT_PATH
import club.xiaojiawei.hs.app.consts.SoftRunModeEnum
import club.xiaojiawei.hs.app.consts.TRAY_EXIT_IMG_NAME
import club.xiaojiawei.hs.app.consts.TRAY_PAUSE_IMG_NAME
import club.xiaojiawei.hs.app.consts.TRAY_SETTINGS_IMG_NAME
import club.xiaojiawei.hs.app.consts.TRAY_START_IMG_NAME
import club.xiaojiawei.hs.app.consts.TRAY_STATISTICS_IMG_NAME
import club.xiaojiawei.hs.app.controller.javafx.MainController
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.SoftProtectedModeEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.listener.GlobalHotkeyListener
import club.xiaojiawei.hs.app.listener.StatisticsListener
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.update.Release
import club.xiaojiawei.hs.app.update.VersionListener
import club.xiaojiawei.hs.app.utils.AOTUtil
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.app.utils.SystemUtil.shutdownSoft
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.common.util.isTrue
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.WString
import javafx.application.Application
import javafx.application.Platform
import javafx.beans.value.ObservableValue
import javafx.stage.Screen
import javafx.stage.Stage
import java.awt.MenuItem
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.io.Closeable
import java.io.File
import java.util.function.Consumer
import java.util.prefs.Preferences
import javax.swing.AbstractAction
import kotlin.system.exitProcess

/**
 * javaFX启动器
 * @author 肖嘉威
 * @date 2023/7/6 9:46
 */
class MainApplication : Application() {
    private var loginSubscription: Closeable? = null

    override fun start(stage: Stage?) {
        loginSubscription = BattleNetAuthService.subscribe(::notifyExpiredLogin)
        runCatching {
            val unlockedVersion = ConfigUtil.getString(ConfigEnum.DEVELOPER_OPTIONS_UNLOCKED_VERSION)
            if (unlockedVersion.isNotEmpty() && unlockedVersion != BuildInfo.VERSION) {
                ConfigUtil.remove(ConfigEnum.DEVELOPER_OPTIONS_UNLOCKED_VERSION)
                ConfigUtil.store()
            }
            for (string in ScriptStatus.programArgs) {
                if (string.startsWith("--window=")) {
                    val windowEnum = WindowEnum.fromString(string.split("=")[1]) ?: break
                    WindowUtil.showStage(windowEnum)
                    WindowUtil.hideLaunchPage()
                    return
                }
            }
            preInit()
            InitializerConfig.initializer.init()
        }.onFailure {
            log.error { it }
        }
        showMainPage()
    }

    override fun stop() {
        loginSubscription?.close()
        loginSubscription = null
        JavaFXUIThreadPoolConfig.SCHEDULED_POOL.shutdownNow()
    }

    private fun notifyExpiredLogin(event: AuthEvent) {
        if (event !is AuthEvent.OperationChanged || event.status != OperationStatusEnum.FAILED ||
            event.error?.code != AuthErrorCodeEnum.SESSION_EXPIRED ||
            (event.kind != AuthEventKindEnum.SELECTION && event.kind != AuthEventKindEnum.LOGIN)
        ) return

        val message = AuthErrorCodeEnum.SESSION_EXPIRED.message
        runUI {
            val stage = WindowUtil.getStage(WindowEnum.MAIN)
            val controller = WindowUtil.getController(WindowEnum.MAIN) as? MainController
            if (controller != null && (stage?.isFocused == true || !ConfigUtil.getBoolean(ConfigEnum.SEND_NOTICE))) {
                controller.getNotificationManagerInstance().showError(message, 4)
            } else {
                SystemUtil.notice(message)
            }
        }
    }

    private fun preInit() {
        Platform.setImplicitExit(false)
        launchService()
        ShutdownHookConfig.init
    }

    private fun showMainPage() {
        if (ScriptStatus.programArgs.stream().anyMatch {
                if (it.startsWith(ARG_PAGE)) {
                    WindowEnum.fromString(it.removePrefix(ARG_PAGE).uppercase())?.let { windowEnum ->
                        WindowUtil.showStage(windowEnum)
                        WindowUtil.hideLaunchPage()
                        return@anyMatch true
                    }
                }
                return@anyMatch false
            }
        ) {
            return
        }
        val stage = WindowUtil.buildStage(WindowEnum.MAIN)
        stage.show()
        WindowUtil.hideLaunchPage()
        afterShowing()
    }

    @Deprecated("")
    private fun setSystemTray() {
        val isPauseItem = MenuItem("开始")
        isPauseItem.addActionListener(
            object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent?) {
                    PauseStatus.asyncSetPause(!PauseStatus.isPause)
                }
            },
        )
        PauseStatus.addChangeListener { observableValue: ObservableValue<out Boolean?>?, aBoolean: Boolean?, isPause: Boolean ->
            if (isPause) {
                isPauseItem.label = "开始"
            } else {
                isPauseItem.label = "暂停"
            }
        }

        val settingsItem = MenuItem("设置")
        settingsItem.addActionListener(
            object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent?) {
                    WindowUtil.showStage(WindowEnum.SETTINGS, WindowUtil.getStage(WindowEnum.MAIN))
                }
            },
        )

        val quitItem = MenuItem("退出")
        quitItem.addActionListener(
            object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent?) {
                    SystemUtil.shutdownSoft()
                }
            },
        )

        SystemUtil.addTray(
            Consumer { e: MouseEvent? ->
//            左键点击
                if (e?.button == 1) {
                    (WindowUtil.getStage(WindowEnum.MAIN)?.isShowing ?: false)
                        .isTrue {
                            WindowUtil.hideAllStage(true)
                        }.isFalse {
                            WindowUtil.showStage(WindowEnum.MAIN)
                        }
                }
            },
            isPauseItem,
            settingsItem,
            quitItem,
        )
    }

    private var trayItemArr: CSystemDll.TrayItem.Reference? = null

    private val initTrayMenu: CSystemDll.TrayMenu.Reference by lazy {
        val startIcon = SystemUtil.getResourcesImgFile(TRAY_START_IMG_NAME).absolutePath
        val pauseIcon = SystemUtil.getResourcesImgFile(TRAY_PAUSE_IMG_NAME).absolutePath
        CSystemDll.TrayMenu.Reference().apply {
            text = trayString(PROGRAM_NAME)
            iconPath = WString(SystemUtil.getTrayIconFile().absolutePath)
            clickCallback =
                object : CSystemDll.TrayCallback {
                    override fun invoke() {
                        val mainStage = WindowUtil.getStage(WindowEnum.MAIN)
                        if (mainStage == null || !mainStage.isShowing || mainStage.isIconified) {
                            WindowUtil.showStage(WindowEnum.MAIN)
                        } else {
                            WindowUtil.hideAllStage()
                        }
                    }
                }
            itemCount = 5
            trayItem = CSystemDll.TrayItem.Reference()
            trayItemArr = trayItem
            val trayItemArr = trayItem!!.toArray(itemCount) as Array<CSystemDll.TrayItem>
            trayItemArr[0].apply {
                id = 1000
                type = CSystemDll.MF_STRING
                text = trayString("开始", "暂停")
                iconPath = trayString(startIcon, pauseIcon)
                callback =
                    object : CSystemDll.TrayCallback {
                        override fun invoke() {
                            PauseStatus.asyncSetPause(!PauseStatus.isPause)
                        }
                    }
            }
            trayItemArr[1].apply {
                id = 1001
                type = CSystemDll.MF_STRING
                text = trayString("设置")
                iconPath = trayString(SystemUtil.getResourcesImgFile(TRAY_SETTINGS_IMG_NAME).absolutePath)
                callback =
                    object : CSystemDll.TrayCallback {
                        override fun invoke() {
                            WindowUtil.showStage(WindowEnum.SETTINGS, WindowUtil.getStage(WindowEnum.MAIN))
                        }
                    }
            }
            trayItemArr[2].apply {
                id = 1002
                type = CSystemDll.MF_STRING
                text = trayString("统计")
                iconPath = trayString(SystemUtil.getResourcesImgFile(TRAY_STATISTICS_IMG_NAME).absolutePath)
                callback =
                    object : CSystemDll.TrayCallback {
                        override fun invoke() {
                            WindowUtil.showStage(WindowEnum.STATISTICS, WindowUtil.getStage(WindowEnum.MAIN))
                        }
                    }
            }
            trayItemArr[3].apply {
                id = 1003
                type = CSystemDll.MF_SEPARATOR
            }
            trayItemArr[4].apply {
                id = 1004
                type = CSystemDll.MF_STRING
                text = trayString("退出")
                iconPath = trayString(SystemUtil.getResourcesImgFile(TRAY_EXIT_IMG_NAME).absolutePath)
                callback =
                    object : CSystemDll.TrayCallback {
                        override fun invoke() {
                            shutdownSoft()
                        }
                    }
            }
            PauseStatus.addChangeListener { _, _, isPause: Boolean ->
                trayItemArr[0].text?.setWideString(0, if (isPause) "开始" else "暂停")
                trayItemArr[0].iconPath?.setWideString(0, if (isPause) startIcon else pauseIcon)
            }
            CSystemDll.INSTANCE.addSystemTray(this).isFalse {
                log.warn { "系统托盘创建失败" }
            }
        }
    }

    private fun launchService() {
        go { GlobalHotkeyListener.launch }
        VersionListener.launch
        WorkRuleListener.launch
        StatisticsListener.launch
    }

    private var aoting = false

    private fun checkArg() {
        val args = this.parameters.raw
        var pause: String? = ""
        for (arg in args) {
            if (arg.startsWith(ARG_AOT)) {
                aoting = true
            } else if (arg.startsWith(ARG_PAUSE)) {
                val split: Array<String?> = arg.split("=".toRegex(), limit = 2).toTypedArray()
                if (split.size > 1) {
                    pause = split[1]
                }
            }
        }
        if ("false" == pause) {
            log.info { "接收到开始参数，开始脚本" }
            Thread.sleep(1000)
            PauseStatus.isPause = false
        } else {
            val preferences = Preferences.userNodeForPackage(this::class.java)
            val key = "used"
            val version = ConfigUtil.getString(ConfigEnum.CURRENT_VERSION)
            if (Release.compareVersion(BuildInfo.VERSION, version) > 0) {
                runUI {
                    WindowUtil.showStage(WindowEnum.ABOUT)
                    WindowUtil.showStage(WindowEnum.VERSION_MSG, WindowUtil.getStage(WindowEnum.MAIN))
                    ConfigUtil.putString(ConfigEnum.CURRENT_VERSION, BuildInfo.VERSION)
                }
            } else {
                if (preferences.get(key, "").isNullOrBlank()) {
                    WindowUtil.showStage(WindowEnum.ABOUT)
                }
            }
            preferences.put(key, "true")
        }
    }

    private fun checkSystem() {
        CSystemDll.INSTANCE.isRunAsAdministrator().isFalse {
            val text = "当前进程不是以管理员启动，功能可能受限"
            log.warn { text }
            SystemUtil.notice(text)
        }

        Screen.getScreens()?.let {
            if (it.size > 1) {
                log.info { "检测到多台显示器，开始运行后${GAME_CN_NAME}窗口不要移动到其他显示器" }
            }
        }
        if (!ConfigUtil.getBoolean(ConfigEnum.INIT_CREATE_AOT_CACHE) && BuildInfo.SOFT_RUN_MODE === SoftRunModeEnum.JAR && !File(
                AOT_FILE_PATH
            ).exists()
        ) {
            runUI {
                AOTUtil.buildAOTAlert().getOrNull()?.show()
            }
            ConfigUtil.putBoolean(ConfigEnum.INIT_CREATE_AOT_CACHE, true)
        }
    }

    private fun afterShowing() {
        submitExtra {
            try {
                initTrayMenu
            } catch (e: Exception) {
                log.error(e) { "系统托盘初始化失败" }
            } catch (e: LinkageError) {
                log.error(e) { "系统托盘原生接口加载失败" }
            }
            checkSystem()
            checkArg()
            val softProtectedMode = ConfigExUtil.getSoftProtectedMode()
            log.info { "软件保护模式: ${softProtectedMode.comment}" }
            when (softProtectedMode) {
                SoftProtectedModeEnum.NORMAL -> {
                    CSystemDll.INSTANCE.protectDirectory(PROTECT_PATH, false)
                }

                SoftProtectedModeEnum.STRONG -> {
                    CSystemDll.INSTANCE.protectDirectory(PROTECT_PATH, true)
                }

                SoftProtectedModeEnum.NONE -> {
                    CSystemDll.INSTANCE.unprotectDirectory(PROTECT_PATH)
                }
            }
            if (aoting) {
                runUI {
                    WindowUtil.showStage(WindowEnum.SETTINGS, WindowUtil.getStage(WindowEnum.MAIN))
                }
                go {
                    Thread.sleep(5000)
                    exitProcess(0)
                }
            }
        }
    }
}

private fun trayString(initial: String, alternate: String = initial): Memory {
    val capacity = (maxOf(initial.length, alternate.length) + 1L) * Native.WCHAR_SIZE
    return Memory(capacity).apply { setWideString(0, initial) }
}

fun main() {
    println(CSystemDll.INSTANCE.isRunAsAdministrator())
}
