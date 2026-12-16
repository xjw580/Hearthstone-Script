package club.xiaojiawei.hs.app.strategy

import club.xiaojiawei.hs.automation.GameWorkflow
import club.xiaojiawei.hs.app.plugin.RequestScreen
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.utils.go
import java.util.concurrent.Future
import java.util.concurrent.ScheduledFuture

/**
 * 管理一次界面进入期间的策略与定时任务
 * @author 肖嘉威
 * @date 2026/11/21 12:06
 */
internal class ModeTasks {
    private val workflow = GameWorkflow()
    private val matchWorkflow = GameWorkflow()
    private var owner: AutomationTask? = null
    private var ownerTask: GameWorkflow.Task? = null
    private var entry: Future<*>? = null
    private val scheduled = mutableListOf<ScheduledFuture<*>>()

    @Synchronized
    fun begin(
        task: AutomationTask,
        key: Pair<RequestScreen, Long>? = null,
        kind: GameWorkflow.KindEnum = GameWorkflow.KindEnum.ENTRY,
    ): Boolean {
        if (!task.isCurrent() || key != null && ownerTask?.let {
                it.kind == kind && it.workRevision == key.second && it.pageRevision == key.first.taskRevision
            } == true) return false
        stop()
        ownerTask = workflow.begin(kind, key?.second ?: 0, key?.first?.taskRevision, task.isCurrent) ?: return false
        owner = task
        return true
    }

    @Synchronized
    fun enter(task: AutomationTask, action: () -> Unit) {
        val work = ownerTask ?: return
        if (owner !== task || !work.isCurrent() || entry != null) return
        entry = go {
            task.run {
                work.checkCurrent()
                action()
                if (work.kind == GameWorkflow.KindEnum.FATAL) work.finish()
            }
        }
    }

    @Synchronized
    fun schedule(task: AutomationTask, create: () -> ScheduledFuture<*>) {
        if (owner === task && ownerTask?.isCurrent() == true) scheduled += create()
    }

    fun <T> matching(task: AutomationTask, action: () -> T): T? {
        val work = synchronized(this) {
            if (owner !== task) return null
            val page = ownerTask ?: return null
            matchWorkflow.begin(GameWorkflow.KindEnum.MATCH, page.workRevision, page.pageRevision, page::isCurrent)
        } ?: return null
        try {
            work.checkCurrent()
            return action()
        } finally {
            work.finish()
        }
    }

    @Synchronized
    fun cancelScheduled(task: AutomationTask) {
        if (owner === task) clearScheduled()
    }

    @Synchronized
    fun stop() {
        owner = null
        ownerTask = null
        workflow.cancel()
        matchWorkflow.cancel()
        entry?.cancel(true)
        entry = null
        clearScheduled()
    }

    private fun clearScheduled() {
        scheduled.forEach { it.cancel(true) }
        scheduled.clear()
    }
}
