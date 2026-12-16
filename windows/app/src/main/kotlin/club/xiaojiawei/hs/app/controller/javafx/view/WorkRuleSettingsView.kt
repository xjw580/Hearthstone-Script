package club.xiaojiawei.hs.app.controller.javafx.view

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.sdk.RunModeEnum
import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.bean.WorkRule
import club.xiaojiawei.hs.app.bean.WorkRuleSet
import club.xiaojiawei.hs.app.bean.WorkTime
import club.xiaojiawei.hs.host.OperateEnum
import javafx.fxml.FXML
import javafx.scene.control.*
import javafx.scene.layout.Pane

/**
 * 工作规则设置页面注入控件
 * @author 肖嘉威
 * @date 2026/11/12 12:25
 */
abstract class WorkRuleSettingsView {
    @FXML
    protected lateinit var accordion: Accordion

    @FXML
    protected lateinit var applyRulePane: TitledPane

    @FXML
    protected lateinit var setRulePane: TitledPane

    @FXML
    protected lateinit var sunComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var satComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var friComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var thuComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var wedComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var tueComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var monComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var everyDayComboBox: ComboBox<WorkRuleSet?>

    @FXML
    protected lateinit var progressModal: ProgressModal

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var noSetCol: TableColumn<WorkRuleSet, Number?>

    @FXML
    protected lateinit var nameSetCol: TableColumn<WorkRuleSet, String?>

    @FXML
    protected lateinit var workRuleSetTable: TableView<WorkRuleSet>

    @FXML
    protected lateinit var selectedWorkRuleTable: TableView<WorkRule>

    @FXML
    protected lateinit var selectedTimeCol: TableColumn<WorkRule, WorkTime?>

    @FXML
    protected lateinit var accountCol: TableColumn<WorkRule, LoginProfile?>

    @FXML
    protected lateinit var selectedAfterOperationCol: TableColumn<WorkRule, Set<OperateEnum>?>

    @FXML
    protected lateinit var selectedDeckPosCol: TableColumn<WorkRule, Set<Int>?>

    @FXML
    protected lateinit var selectedRunModeCol: TableColumn<WorkRule, RunModeEnum?>

    @FXML
    protected lateinit var selectedStrategyCol: TableColumn<WorkRule, String?>

    @FXML
    protected lateinit var selectedEnableCol: TableColumn<WorkRule, Boolean>

    @FXML
    protected lateinit var rootPane: Pane
}
