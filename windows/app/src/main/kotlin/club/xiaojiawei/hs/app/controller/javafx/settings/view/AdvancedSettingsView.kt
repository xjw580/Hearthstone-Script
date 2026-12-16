package club.xiaojiawei.hs.app.controller.javafx.settings.view

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.component.ConfigComboBox
import club.xiaojiawei.hs.app.component.ConfigSwitch
import club.xiaojiawei.hs.app.component.SettingHBox
import club.xiaojiawei.hs.app.enums.GameStartupModeEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.enums.SoftProtectedModeEnum
import javafx.fxml.FXML
import javafx.scene.control.*
import javafx.scene.layout.Pane
import javafx.scene.layout.StackPane

/**
 * @author 肖嘉威
 * @date 2025/3/7 16:11
 */
abstract class AdvancedSettingsView {

    @FXML
    protected lateinit var refreshACBtn: Button

    @FXML
    protected lateinit var autoStartPane: SettingHBox

    @FXML
    protected lateinit var aotPane: Pane

    @FXML
    protected lateinit var powerBootSwitch: ConfigSwitch

    @FXML
    protected lateinit var onlyRuntimeProtectSwitch: ConfigSwitch

    @FXML
    protected lateinit var onlyRuntimeProtectItem: SettingHBox

    @FXML
    protected lateinit var mouseControlModeComboBox: ConfigComboBox<MouseControlModeEnum>

    @FXML
    protected lateinit var giteeUpdateSource: RadioButton

    @FXML
    protected lateinit var githubUpdateSource: RadioButton

    @FXML
    protected lateinit var customUpdateSource: RadioButton

    @FXML
    protected lateinit var updateSourceToggle: ToggleGroup

    @FXML
    protected lateinit var pauseHotKey: TextField

    @FXML
    protected lateinit var exitHotKey: TextField

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var topGameWindow: ConfigSwitch

    @FXML
    protected lateinit var rootPane: StackPane

    @FXML
    protected lateinit var refreshDriver: Button

    @FXML
    protected lateinit var gameStartupModeComboBox: ConfigComboBox<GameStartupModeEnum>

    @FXML
    protected lateinit var softProtectedModeComboBox: ConfigComboBox<SoftProtectedModeEnum>

    @FXML
    protected lateinit var aotFlushBtn: Button

}
