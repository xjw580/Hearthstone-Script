package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.utils.runUI
import javafx.beans.value.ChangeListener

/**
 * 脚本暂停状态
 * @author 肖嘉威
 * @date 2023/7/5 15:04
 */
object PauseStatus {

    internal val work = WorkState(
        stopTasks = TaskManager::closeAllTasks,
        onPauseChanged = { paused ->
            if (paused) WorkAccountCoordinator.onPause()
            Core.onPauseChanged(paused)
        },
        onWorkChanged = Core::onWorkChanged,
        publishUI = { update -> runUI { update() } },
    )

    var isPause: Boolean
        get() {
            return work.paused
        }
        set(value) {
            work.setPaused(value)
        }

    fun setPauseReturn(isPaused: Boolean): Boolean {
        isPause = isPaused
        return isPause
    }

    fun asyncSetPause(isPaused: Boolean) {
        EXTRA_THREAD_POOL.submit {
            this.isPause = isPaused
        }
    }

    fun addChangeListener(listener: ChangeListener<Boolean>) {
        work.pauseProperty.addListener(listener)
    }

    fun removeChangeListener(listener: ChangeListener<Boolean>) {
        work.pauseProperty.removeListener(listener)
    }

}
