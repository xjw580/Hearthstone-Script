package club.xiaojiawei.hs.app.controller.javafx.settings.view

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.controls.Switch
import club.xiaojiawei.hs.app.auth.LoginProfileInfo
import javafx.fxml.FXML
import javafx.scene.control.Button
import javafx.scene.control.Hyperlink
import javafx.scene.control.Label
import javafx.scene.control.ListView
import javafx.scene.control.MenuItem
import javafx.scene.layout.FlowPane
import javafx.scene.layout.StackPane

/**
 * @author 肖嘉威
 * @date 2026/11/9 13:06
 */
abstract class AccountManagementView {

    @FXML
    protected lateinit var rootPane: StackPane

    @FXML
    protected lateinit var profileRoot: Hyperlink

    @FXML
    protected lateinit var startWithoutBattleNet: Switch

    @FXML
    protected lateinit var profiles: ListView<LoginProfileInfo>

    @FXML
    protected lateinit var refresh: MenuItem

    @FXML
    protected lateinit var create: MenuItem

    @FXML
    protected lateinit var complete: Button

    @FXML
    protected lateinit var cancel: Button

    @FXML
    protected lateinit var select: MenuItem

    @FXML
    protected lateinit var reloadSession: MenuItem

    @FXML
    protected lateinit var switchAccount: MenuItem

    @FXML
    protected lateinit var clear: MenuItem

    @FXML
    protected lateinit var rename: MenuItem

    @FXML
    protected lateinit var delete: MenuItem

    @FXML
    protected lateinit var waiting: Label

    @FXML
    protected lateinit var loginActions: FlowPane

    @FXML
    protected lateinit var progressModal: ProgressModal

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var selectBtn: Button

    @FXML
    protected lateinit var importBtn: Button

    @FXML
    protected lateinit var exportBtn: Button

}
