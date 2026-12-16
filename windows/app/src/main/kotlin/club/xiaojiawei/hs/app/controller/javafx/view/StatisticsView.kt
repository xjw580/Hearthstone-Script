package club.xiaojiawei.hs.app.controller.javafx.view

import club.xiaojiawei.controls.Date
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.controls.ico.OfflineIco
import club.xiaojiawei.controls.ico.OnlineIco
import club.xiaojiawei.hs.app.controller.javafx.StatisticsController
import javafx.fxml.FXML
import javafx.scene.control.ComboBox
import javafx.scene.layout.StackPane
import javafx.scene.text.Text

/**
 * 统计页面注入控件
 * @author 肖嘉威
 * @date 2026/11/12 12:25
 */
abstract class StatisticsView {
    @FXML
    protected lateinit var totalDuration: Text

    @FXML
    protected lateinit var totalEXP: Text

    @FXML
    protected lateinit var avgWR: Text

    @FXML
    protected lateinit var totalCount: Text

    @FXML
    protected lateinit var wrPane: StackPane

    @FXML
    protected lateinit var strategyComboBox: ComboBox<StatisticsController.StrategyItem>

    @FXML
    protected lateinit var mainProgressModal: ProgressModal

    @FXML
    protected lateinit var unBindIco: OfflineIco

    @FXML
    protected lateinit var bindIco: OnlineIco

    @FXML
    protected lateinit var startDate: Date

    @FXML
    protected lateinit var endDate: Date

    @FXML
    protected lateinit var durationPane: StackPane

    @FXML
    protected lateinit var timePane: StackPane

    @FXML
    protected lateinit var runModePane: StackPane

    @FXML
    protected lateinit var strategyPane: StackPane

    @FXML
    protected lateinit var rootPane: StackPane
}
