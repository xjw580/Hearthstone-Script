package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.app.bean.WorkRuleSet
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.service.WorkSchedule
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import javafx.beans.property.ReadOnlyListProperty
import javafx.beans.property.ReadOnlyListWrapper
import javafx.collections.FXCollections
import java.time.LocalDate

/**
 * @author 肖嘉威
 * @date 2025/4/10 13:11
 */
object WorkRuleStatus {
    private val workRuleSettingListeners = mutableListOf<(List<String>, String?) -> Unit>()

    private val workRuleSetListeners = mutableListOf<(List<WorkRuleSet>, String?) -> Unit>()

    private val workRuleSetting by lazy {
        ReadOnlyListWrapper<String>(FXCollections.observableArrayList<String>(ConfigExUtil.getWorkRuleSetting()))
    }

    private val workRuleSet by lazy {
        ReadOnlyListWrapper<WorkRuleSet>(FXCollections.observableArrayList<WorkRuleSet>(ConfigExUtil.getWorkRuleSet()))
    }

    fun readOnlyWorkRuleSetting(): ReadOnlyListProperty<String> = workRuleSetting.readOnlyProperty

    fun readOnlyWorkRuleSet(): ReadOnlyListProperty<WorkRuleSet> = workRuleSet.readOnlyProperty

    fun nowWorkRuleSet(): WorkRuleSet? = workRuleSet.find { it.id == workRuleSetting[LocalDate.now().dayOfWeek.value - 1] }

    fun addWorkRuleSettingListener(listener: (List<String>, String?) -> Unit) {
        workRuleSettingListeners.add(listener)
    }

    fun removeWorkRuleSettingListener(listener: (List<String>, String?) -> Unit) {
        workRuleSettingListeners.remove(listener)
    }

    fun addWorkRuleSetListener(listener: (List<WorkRuleSet>, String?) -> Unit) {
        workRuleSetListeners.add(listener)
    }

    fun removeWorkRuleSetListener(listener: (List<WorkRuleSet>, String?) -> Unit) {
        workRuleSetListeners.remove(listener)
    }

    @Volatile
    private var published: WorkSchedule.Snapshot? = null

    internal fun scheduleSnapshot(): WorkSchedule.Snapshot = published ?: synchronized(this) {
        published ?: WorkSchedule.Snapshot(ConfigExUtil.getWorkRuleSet(), ConfigExUtil.getWorkRuleSetting())
            .also { published = it }
    }

    fun storeSchedule(sets: List<WorkRuleSet>, days: List<String>) {
        val copied = sets.map { it.clone() }
        val applied = days.toList()
        ConfigExUtil.storeWorkRuleSet(copied)
        ConfigExUtil.storeWorkRuleSetting(applied)
        published = WorkSchedule.Snapshot(copied, applied)
        workRuleSet.setAll(copied)
        workRuleSetting.setAll(applied)
        workRuleSetListeners.toList().forEach { it(workRuleSet, null) }
        workRuleSettingListeners.toList().forEach { it(workRuleSetting, null) }
        WorkAccountCoordinator.invalidate()
        WorkRuleListener.checkWork()
        WorkRuleListener.tryWork()
    }

    fun storeWorkRuleSetting(
        workRuleSettingList: List<String> = workRuleSetting,
        changeId: String? = null,
    ) {
        ConfigExUtil.storeWorkRuleSetting(workRuleSettingList)
        if (workRuleSettingList !== workRuleSetting) {
            workRuleSetting.setAll(workRuleSettingList)
        }
        workRuleSettingListeners.toList().forEach { listener ->
            listener.invoke(workRuleSetting, changeId)
        }
        published = WorkSchedule.Snapshot(workRuleSet, workRuleSetting)
        WorkAccountCoordinator.invalidate()
        WorkRuleListener.checkWork()
        WorkRuleListener.tryWork()
    }

    fun storeWorkRuleSet(
        workRuleSetList: List<WorkRuleSet> = workRuleSet,
        changeId: String? = null,
    ) {
        ConfigExUtil.storeWorkRuleSet(workRuleSetList)
        if (workRuleSetList !== workRuleSet) {
            workRuleSet.setAll(workRuleSetList)
        }
        workRuleSetListeners.toList().forEach { listener ->
            listener.invoke(workRuleSet, changeId)
        }
        published = WorkSchedule.Snapshot(workRuleSet, workRuleSetting)
        WorkAccountCoordinator.invalidate()
        WorkRuleListener.checkWork()
        WorkRuleListener.tryWork()
    }
}
