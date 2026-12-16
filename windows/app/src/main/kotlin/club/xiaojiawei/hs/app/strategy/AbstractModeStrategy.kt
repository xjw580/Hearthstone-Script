package club.xiaojiawei.hs.app.strategy

import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.interfaces.ModeStrategy
import club.xiaojiawei.hs.app.interfaces.closer.ScheduledCloser
import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.app.plugin.DesktopRequestGate
import club.xiaojiawei.hs.app.plugin.DesktopRequestService
import club.xiaojiawei.hs.app.plugin.RequestScreen
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.GameWorkflow
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.automation.ModePageTask
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.ScreenModeLog
import java.util.concurrent.CancellationException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 游戏模式抽象类
 * @author 肖嘉威
 * @date 2022/11/26 17:39
 */
abstract class AbstractModeStrategy<T> : ModeStrategy<T> {

    override fun entering(state: RequestScreen, t: T?) {
        if (state.current?.modeStrategy !== this || state.pending != null) return
        val scope = ModePageTask(state, Mode::requestScreen)
        val attempt = WorkAccountCoordinator.revision
        val task = WorkAccountCoordinator.pageTask(attempt, state.current.name).forPage(scope::isCurrent)
        val kind = GameWorkflow.next(fatal = ModeNavigation.isFatal(state.shared()), canPoll = true, needsEntry = true)
            ?: return
        if (!tasks.begin(task, state to attempt, kind)) return
        if (preparesOwnEntry() || DesktopPageEnum.entries.none { it.mode == state.current }) {
            tasks.enter(task) {
                ScreenModeLog.switched(state.current.screen)
                afterEnter(t, task)
            }
            return
        }
        val preparation = try {
            DesktopRequestService.prepareEntering(state)
        } catch (failure: Exception) {
            task.fail(failure)
            return
        }
        preparation.whenComplete { ready, failure ->
            if (failure != null) {
                task.fail(failure)
            } else if (ready == true) tasks.enter(task) {
                if (DesktopRequestService.claimEntering(state, preparation)) {
                    ScreenModeLog.switched(state.current.screen)
                    afterEnter(t, task)
                }
            }
        }
    }

    protected open fun preparesOwnEntry(): Boolean = false

    protected abstract fun afterEnter(t: T?, task: AutomationTask)

    protected fun checkPage(task: AutomationTask) {
        if (!task.isCurrent() || Thread.currentThread().isInterrupted)
            throw CancellationException("已离开当前界面或工作任务已停止")
    }

    protected fun clickPage(control: PageControlRef, cancelSelection: Boolean = true, checkCancelled: () -> Unit) =
        DesktopRequestGate.shared.acquire(checkCancelled).use {
            GameUtil.leftPageButtonClick(control, cancelSelection, checkCancelled)
        }

    protected fun schedule(task: AutomationTask, create: () -> ScheduledFuture<*>) {
        tasks.schedule(task, create)
    }

    protected fun cancelScheduled(task: AutomationTask) {
        tasks.cancelScheduled(task)
    }

    protected fun <R> matching(task: AutomationTask, action: () -> R): R? = tasks.matching(task, action)

    protected fun scheduleMatching(task: AutomationTask, poll: () -> Unit) {
        cancelScheduled(task)
        schedule(task) {
            EXTRA_THREAD_POOL.scheduleWithFixedDelay(
                task.runnable { matching(task, poll) },
                GameWorkflow.MATCH_RETRY_MILLIS, GameWorkflow.MATCH_RETRY_MILLIS, TimeUnit.MILLISECONDS,
            )
        }
    }


    companion object : ScheduledCloser {

        init {
            TaskManager.addTask(this)
        }

        const val INTERVAL_TIME: Long = 5000
        const val DELAY_TIME: Long = 1000

        private val tasks = ModeTasks()

        fun cancelAllTask() {
            tasks.stop()
        }

        override fun stopAll() {
            cancelAllTask()
        }

    }

}
