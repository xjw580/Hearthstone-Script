package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.Modal
import club.xiaojiawei.controls.ico.FailIco
import club.xiaojiawei.controls.ico.OKIco
import club.xiaojiawei.controls.ico.WarnIco
import club.xiaojiawei.hs.host.update.ReleaseRepositoryEnum
import club.xiaojiawei.hs.app.bean.HotKey
import club.xiaojiawei.hs.app.consts.AOT_FILE_PATH
import club.xiaojiawei.hs.app.consts.AOT_PATH
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.PROTECT_PATH
import club.xiaojiawei.hs.app.consts.SoftRunModeEnum
import club.xiaojiawei.hs.app.consts.UNLOCK_BATCH_NAME
import club.xiaojiawei.hs.app.consts.UNLOCK_FILE
import club.xiaojiawei.hs.app.controller.javafx.settings.view.AdvancedSettingsView
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.enums.SoftProtectedModeEnum
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.listener.GlobalHotkeyListener
import club.xiaojiawei.hs.app.utils.AOTUtil
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.getString
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.putString
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.kt.dsl.*
import com.melloware.jintellitype.JIntellitypeConstants
import javafx.event.ActionEvent
import javafx.event.EventHandler
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.*
import kotlin.collections.addAll
import kotlin.io.path.Path

/**
 * @author 肖嘉威
 * @date 2023/9/10 15:07
 */
class AdvancedSettingsController : AdvancedSettingsView(), StageHook, Initializable {

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        checkEnableAOT()
        initValue()
        listen()
    }

    override fun onShown() {
        refreshAOTCache()
        checkACStatus()
    }

    private fun checkEnableAOT() {
        if (BuildInfo.SOFT_RUN_MODE === SoftRunModeEnum.NATIVE) {
            aotPane.isVisible = false
            aotPane.isManaged = false
        }
    }

    private fun initValue() {
        val updateSource = ConfigUtil.getString(ConfigEnum.UPDATE_SOURCE)
        if (updateSource.isBlank() || updateSource.equals(ReleaseRepositoryEnum.GITEE.label, ignoreCase = true)) {
            giteeUpdateSource.isSelected = true
        } else if (updateSource.equals(ReleaseRepositoryEnum.GITHUB.label, ignoreCase = true)) {
            githubUpdateSource.isSelected = true
        } else if (updateSource.equals(ReleaseRepositoryEnum.CUSTOM.label, ignoreCase = true)) {
            customUpdateSource.isSelected = true
        } else {
            notificationManager.showWarn("当前版本不支持更新源：$updateSource，请重新选择", 5)
        }
        giteeUpdateSource.text = ReleaseRepositoryEnum.GITEE.label
        githubUpdateSource.text = ReleaseRepositoryEnum.GITHUB.label
        customUpdateSource.text = ReleaseRepositoryEnum.CUSTOM.label

        val isDrive = mouseControlModeComboBox.value === MouseControlModeEnum.DRIVE
        refreshDriver.isVisible = isDrive
        refreshDriver.isManaged = isDrive

        val pauseKey = ConfigExUtil.getPauseHotKey()
        if (pauseKey != null) {
            pauseHotKey.text = pauseKey.toString()
        }
        val exitKey = ConfigExUtil.getExitHotKey()
        if (exitKey != null) {
            exitHotKey.text = exitKey.toString()
        }

        refreshAOTCache()
    }

    private fun listen() {
        autoStartPane.visibleProperty().bind(powerBootSwitch.statusProperty())
        autoStartPane.managedProperty().bind(powerBootSwitch.statusProperty())

//        监听更新源
        updateSourceToggle.selectedToggleProperty().addListener { _, _, newValue ->
            ConfigUtil.putString(ConfigEnum.UPDATE_SOURCE, (newValue as ToggleButton).text)
        }
//        监听鼠标模式开关
        mouseControlModeComboBox.configChangeHandler = { _, newValue ->
            ConfigExUtil.storeMouseControlMode(newValue)
            val isDrive = ConfigExUtil.getMouseControlMode() === MouseControlModeEnum.DRIVE
            refreshDriver.isVisible = isDrive
            refreshDriver.isManaged = isDrive
            topGameWindow.status =
                (newValue === MouseControlModeEnum.EVENT || newValue === MouseControlModeEnum.DRIVE)
        }
        var isCycle = false
        onlyRuntimeProtectItem.isDisable = softProtectedModeComboBox.value === SoftProtectedModeEnum.NONE
        softProtectedModeComboBox.configChangeHandler = change@{ oldValue, newValue ->
            onlyRuntimeProtectItem.isDisable = newValue === SoftProtectedModeEnum.NONE
            if (isCycle) return@change
            CSystemDll.INSTANCE.unprotectDirectory(PROTECT_PATH)
            if (newValue === SoftProtectedModeEnum.STRONG) {
                Modal(rootPane, "确定使用${SoftProtectedModeEnum.STRONG.comment}保护吗？", label {
                    +"${UNLOCK_BATCH_NAME}将备份至桌面,用于恢复"
                    settings {
                        contentDisplay = ContentDisplay.RIGHT
                    }
                    graphic(button {
                        +"打开位置"
                        onAction {
                            SystemUtil.findBatFile(UNLOCK_FILE).onSuccess {
                                SystemUtil.openFileAndSelect(it)
                            }.onFailure { notificationManager.showError("打开失败", it.message, 3) }
                        }
                        style(styleSize = StyleSize.SMALL)
                    })
                }, {
                    SystemUtil.findBatFile(UNLOCK_FILE).onSuccess {
                        Files.copy(
                            it.toPath(),
                            Path(System.getProperty("user.home"), "Desktop", UNLOCK_BATCH_NAME),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                        ConfigExUtil.storeSoftProtectedMode(newValue)
                        go {
                            Thread.sleep(3000)
                            CSystemDll.INSTANCE.protectDirectory(PROTECT_PATH, true)
                            runUI {
                                notificationManager.showSuccess("开启强力保护成功", 3)
                            }
                        }
                    }.onFailure {
                        notificationManager.showError("无法备份${UNLOCK_BATCH_NAME}, 取消操作", it.message, 3)
                    }
                }, {
                    isCycle = true
                    softProtectedModeComboBox.value = oldValue
                    isCycle = false
                }).show()
            } else if (newValue === SoftProtectedModeEnum.NORMAL) {
                CSystemDll.INSTANCE.protectDirectory(PROTECT_PATH, false)
                ConfigExUtil.storeSoftProtectedMode(newValue)
            } else {
                ConfigExUtil.storeSoftProtectedMode(newValue)
            }
        }

        pauseHotKey.onKeyPressed = EventHandler { event: KeyEvent ->
            val hotKey = plusModifier(event)
            if (hotKey != null) {
                if (hotKey.keyCode == 0) {
                    pauseHotKey.text = ""
                    ConfigExUtil.storePauseHotKey(hotKey)
                    GlobalHotkeyListener.reload()
                    notificationManager.showSuccess("开始/暂停热键热键已删除", 2)
                } else {
                    pauseHotKey.text = hotKey.toString()
                    ConfigExUtil.storePauseHotKey(hotKey)
                    GlobalHotkeyListener.reload()
                    notificationManager.showSuccess("开始/暂停热键已修改", 2)
                }
            }
        }
        pauseHotKey.onKeyReleased = EventHandler { event: KeyEvent ->
            this.reduceModifier(
                event
            )
        }
        pauseHotKey.focusedProperty().addListener { observable, oldValue, newValue ->
            if (!newValue) {
                modifier = 0
            }
        }

        exitHotKey.onKeyPressed = EventHandler { event: KeyEvent ->
            val hotKey = plusModifier(event)
            if (hotKey != null) {
                if (hotKey.keyCode == 0) {
                    exitHotKey.text = ""
                    ConfigExUtil.storeExitHotKey(hotKey)
                    GlobalHotkeyListener.reload()
                    notificationManager.showSuccess("退出热键已删除", 2)
                } else {
                    exitHotKey.text = hotKey.toString()
                    ConfigExUtil.storeExitHotKey(hotKey)
                    GlobalHotkeyListener.reload()
                    notificationManager.showSuccess("退出热键已修改", 2)
                }
            }
        }
        exitHotKey.onKeyReleased = EventHandler { event: KeyEvent ->
            this.reduceModifier(
                event
            )
        }
        exitHotKey.focusedProperty().addListener { observable, oldValue, newValue ->
            if (!newValue) {
                modifier = 0
            }
        }
    }

    private var modifier = 0

    private fun plusModifier(event: KeyEvent): HotKey? {
        if (event.code == KeyCode.ALT) {
            modifier += JIntellitypeConstants.MOD_ALT
        } else if (event.code == KeyCode.CONTROL) {
            modifier += JIntellitypeConstants.MOD_CONTROL
        } else if (event.code == KeyCode.SHIFT) {
            modifier += JIntellitypeConstants.MOD_SHIFT
        } else if (event.code == KeyCode.WINDOWS) {
            modifier += JIntellitypeConstants.MOD_WIN
        } else if (event.code == KeyCode.BACK_SPACE) {
            return HotKey()
        } else {
            val code = event.code.code
            if (code >= KeyCode.A.code && code <= KeyCode.Z.code) {
                return HotKey(modifier, code)
            }
        }
        return null
    }

    private fun reduceModifier(event: KeyEvent) {
        if (event.code == KeyCode.ALT) {
            modifier -= JIntellitypeConstants.MOD_ALT
        } else if (event.code == KeyCode.CONTROL) {
            modifier -= JIntellitypeConstants.MOD_CONTROL
        } else if (event.code == KeyCode.SHIFT) {
            modifier -= JIntellitypeConstants.MOD_SHIFT
        } else if (event.code == KeyCode.WINDOWS) {
            modifier -= JIntellitypeConstants.MOD_WIN
        }
    }

    @FXML
    private fun refreshDriver(actionEvent: ActionEvent) {
        val res = CSystemDll.safeRefreshDriver()
        if (res >= 0) {
            notificationManager.showSuccess("刷新驱动成功", 2)
        } else {
            notificationManager.showError("刷新驱动失败", 2)
        }
    }

    @FXML
    private fun createAOTCache() {
        AOTUtil.buildAOTAlert {
            refreshAOTCache()
        }.onSuccess {
            it.show()
        }.onFailure {
            notificationManager.showError(it.message, 3)
        }
    }

    @FXML
    private fun refreshAOTCache(action: ActionEvent? = null) {
        aotFlushBtn.graphic = if (File(AOT_FILE_PATH).exists()) OKIco() else FailIco()
    }

    @FXML
    private fun openAOTCacheDir() {
        SystemUtil.openFile(AOT_PATH)
    }

    @FXML
    private fun settingCustomUpdateSource() {
        var domain = ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN.defaultValue
        var user = ConfigEnum.CUSTOM_UPDATE_SERVER_USER.defaultValue
        val content = gridPane {
            hgap(10.0)
            vgap(10.0)
            row {
                cell {
                    label {
                        +"主机"
                        style()
                    }
                }
                cell {
                    textField {
                        +ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN.getString()
                        promptText(ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN.defaultValue)
                        settings {
                            textProperty().addListener { _, _, newValue ->
                                domain = newValue.trim()
                            }
                        }
                        style()
                    }
                }
            }
            row {
                cell {
                    label {
                        +"用户名"
                        style()
                    }
                }
                cell {
                    textField {
                        +ConfigEnum.CUSTOM_UPDATE_SERVER_USER.getString()
                        promptText(ConfigEnum.CUSTOM_UPDATE_SERVER_USER.defaultValue)
                        settings {
                            textProperty().addListener { _, _, newValue ->
                                user = newValue.trim()
                            }
                        }
                        style()
                    }
                }
            }
        }
        Modal(
            rootPane, "自定义更新源", content, {
                ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN.putString(domain)
                ConfigEnum.CUSTOM_UPDATE_SERVER_USER.putString(user)
            }).show()
    }

    @FXML
    private fun checkACStatus() {
        val acDllName = "libacsdk_x64.dll"
        val tooltip =
            if (!GameUtil.isAliveOfGame()) {
                "${GAME_CN_NAME}未运行"
            } else if (CSystemDll.INSTANCE.isDllLoadedInProcess(
                    CSystemDll.INSTANCE.findProcessId(
                        GAME_PROGRAM_NAME,
                        true
                    ), acDllName
                )
            ) {
                "${GAME_CN_NAME}已加载${acDllName}"
            } else {
                "${GAME_CN_NAME}未加载${acDllName}"
            }
        val ico =
            if (!GameUtil.isAliveOfGame()) {
                OKIco()
            } else if (CSystemDll.INSTANCE.isDllLoadedInProcess(
                    CSystemDll.INSTANCE.findProcessId(
                        GAME_PROGRAM_NAME,
                        true
                    ), acDllName
                )
            ) {
                WarnIco()
            } else {
                OKIco()
            }
        refreshACBtn.graphic = ico
        refreshACBtn.tooltip = Tooltip(tooltip)
    }

}
