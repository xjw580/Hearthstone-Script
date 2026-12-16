package club.xiaojiawei.hs.app.component

import club.xiaojiawei.controls.Time
import club.xiaojiawei.hs.app.bean.WorkRule
import club.xiaojiawei.hs.app.bean.WorkTime
import club.xiaojiawei.hs.app.status.WorkRuleStatus
import javafx.fxml.FXML
import javafx.fxml.FXMLLoader
import javafx.scene.control.CheckBox
import javafx.scene.layout.HBox

/**
 * @author 肖嘉威
 * @date 2025/4/10 13:03
 */
class WorkTimeItem(val workRule: WorkRule, val changeId: String) : HBox() {

    @FXML
    protected lateinit var startTime: Time

    @FXML
    protected lateinit var endTime: Time

    @FXML
    protected lateinit var enableCheckBox: CheckBox

    init {
        val fxmlLoader = FXMLLoader(javaClass.getResource("/fxml/component/WorkTimeItem.fxml"))
        fxmlLoader.setRoot(this)
        fxmlLoader.setController(this)
        fxmlLoader.load<Any>()
        afterLoaded()
    }

    private fun afterLoaded() {
        startTime.time = workRule.workTime.startTime
        endTime.time = workRule.workTime.endTime
        enableCheckBox.isSelected = workRule.enable

        startTime.readOnlyTimeProperty().addListener { observable, oldValue, newValue ->
            newValue ?: return@addListener
            workRule.workTime = WorkTime(WorkTime.pattern.format(newValue), workRule.workTime.endTime)
            if (newValue > endTime.localTime) {
                endTime.localTime = newValue
            }
            WorkRuleStatus.storeWorkRuleSet(changeId = changeId)

        }

        endTime.readOnlyTimeProperty().addListener { observable, oldValue, newValue ->
            newValue ?: return@addListener
            workRule.workTime = WorkTime(workRule.workTime.startTime, WorkTime.pattern.format(newValue))
            if (newValue < startTime.localTime) {
                startTime.localTime = newValue
            }
            WorkRuleStatus.storeWorkRuleSet(changeId = changeId)
        }

        enableCheckBox.selectedProperty().addListener { observable, oldValue, newValue ->
            workRule.enable = newValue
            WorkRuleStatus.storeWorkRuleSet(changeId = changeId)
        }
    }
}