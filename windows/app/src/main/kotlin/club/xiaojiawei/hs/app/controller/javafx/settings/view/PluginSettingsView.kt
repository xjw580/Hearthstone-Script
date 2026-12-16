package club.xiaojiawei.hs.app.controller.javafx.settings.view

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.app.component.PluginItem
import club.xiaojiawei.hs.sdk.StrategyDescriptor
import javafx.fxml.FXML
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ListView
import javafx.scene.control.Tab
import javafx.scene.control.TabPane
import javafx.scene.control.TextField
import javafx.scene.layout.FlowPane
import javafx.scene.layout.StackPane

/**
 * @author 肖嘉威
 * @date 2026/11/5 22:21
 */
abstract class PluginSettingsView {
    @FXML
    protected lateinit var pluginListView: ListView<PluginItem>

    @FXML
    protected lateinit var pluginSearch: TextField

    @FXML
    protected lateinit var pluginPlaceholder: Label

    @FXML
    protected lateinit var pluginName: Label

    @FXML
    protected lateinit var pluginVersion: Label

    @FXML
    protected lateinit var pluginAuthor: Label

    @FXML
    protected lateinit var pluginSdk: Label

    @FXML
    protected lateinit var strategyListView: ListView<StrategyDescriptor>

    @FXML
    protected lateinit var pluginIntroduction: Label

    @FXML
    protected lateinit var pluginTabs: TabPane

    @FXML
    protected lateinit var settingsTab: Tab

    @FXML
    protected lateinit var settingsContent: StackPane

    @FXML
    protected lateinit var statusLabel: Label

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var progressModal: ProgressModal

    @FXML
    protected lateinit var strategyName: Label

    @FXML
    protected lateinit var strategyModes: FlowPane

    @FXML
    protected lateinit var strategyIntroduction: Label

    @FXML
    protected lateinit var copyDeckButton: Button
}
