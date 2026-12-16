package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.host.WorkRuntime
import javafx.beans.property.ReadOnlyBooleanWrapper

/**
 * 工作状态与任务轮次
 * @author 肖嘉威
 * @date 2026/11/20 23:35
 */
internal class WorkState(
    private val stopTasks: () -> Unit,
    private val onPauseChanged: (Boolean) -> Unit,
    private val onWorkChanged: (Boolean) -> Unit,
    private val publishUI: (() -> Unit) -> Unit,
) {
    val runtime = WorkRuntime()
    private val pauseEvents = ReadOnlyBooleanWrapper(true)
    private val workEvents = ReadOnlyBooleanWrapper(false)
    private val workTransitions = ReadOnlyBooleanWrapper(false)
    val pauseProperty = pauseEvents.readOnlyProperty
    val workProperty = workEvents.readOnlyProperty
    val workTransitionProperty = workTransitions.readOnlyProperty

    val paused get() = runtime.paused
    val working get() = runtime.working
    val revision get() = runtime.revision

    fun nextRevision(): Long = runtime.nextRevision()

    fun invalidatePendingWork(hasActiveRule: Boolean): Boolean = runtime.invalidatePendingWork(hasActiveRule)

    fun isWorking(attempt: Long): Boolean = runtime.isWorking(attempt)

    fun isWaiting(attempt: Long): Boolean = runtime.isWaiting(attempt)

    @Synchronized
    fun setPaused(value: Boolean, expected: Long? = null): Boolean {
        val wasWorking = working
        if (!runtime.setPaused(value, expected)) return false
        if (value) {
            stopTasks()
            if (wasWorking) publishWork(false)
        }
        onPauseChanged(value)
        publishUI { pauseEvents.set(paused) }
        return true
    }

    @Synchronized
    fun startWorking(attempt: Long): Boolean {
        val wasWorking = working
        if (!runtime.startWorking(attempt)) return false
        if (!wasWorking) publishWork(true)
        return true
    }

    @Synchronized
    fun stopWorking(attempt: Long): Long? {
        val wasWorking = working
        val stopped = runtime.stopWorking(attempt) ?: return null
        stopTasks()
        if (wasWorking) publishWork(false)
        return stopped
    }

    private fun publishWork(value: Boolean) {
        onWorkChanged(value)
        workTransitions.set(value)
        publishUI { workEvents.set(working) }
    }
}
