package club.xiaojiawei.hs.app.controller.javafx.settings.view

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.app.component.ConfigComboBox
import club.xiaojiawei.hs.app.component.SettingHBox
import club.xiaojiawei.hs.app.enums.GameCaptureModeEnum
import javafx.fxml.FXML
import javafx.scene.control.*
import javafx.scene.image.ImageView
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox

/**
 * 开发者设置页面注入控件
 * @author 肖嘉威
 * @date 2026/11/12 12:25
 */
abstract class DeveloperSettingsView {
    @FXML
    protected lateinit var platformIco: ImageView

    @FXML
    protected lateinit var gameIco: ImageView

    @FXML
    protected lateinit var refreshInjectStatusBtn: Button

    @FXML
    protected lateinit var progressModal: ProgressModal

    @FXML
    protected lateinit var rootPane: StackPane

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var fileLogLevelComboBox: ConfigComboBox<String>

    @FXML
    protected lateinit var gameCaptureModeComboBox: ConfigComboBox<GameCaptureModeEnum>

    @FXML
    protected lateinit var wgcHdrToSdrItem: SettingHBox

    @FXML
    protected lateinit var captureSettings: VBox

    @FXML
    protected lateinit var cardDBItem: SettingHBox

    @FXML
    protected lateinit var cardArtworkIndexItem: SettingHBox
}
