package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.GameplayTakeover
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 选择游戏任务，并管理单次工作与页面范围内的执行许可。
 * @author 肖嘉威
 * @date 2026/11/29 00:44
 */
class GameWorkflow(private val nanoTime: () -> Long = System::nanoTime) {
    enum class KindEnum { ENTRY, MATCH, CANCEL_MATCH, CONCEDE, SETTLEMENT, FATAL, RECONNECT }

    @Volatile
    private var foreground: Task? = null

    @Volatile
    private var reconnect: Task? = null

    private var lastMatch: Attempt? = null
    private var lastFailure: Attempt? = null
    private var handledFatalPage: Long? = null
    private var handledRecovery: Pair<Long, Long?>? = null

    val isRunning: Boolean get() = foreground != null

    fun begin(kind: KindEnum, workRevision: Long, pageRevision: Long?, isCurrent: () -> Boolean): Task? {
        if (!isCurrent()) return null
        synchronized(this) {
            if (kind == KindEnum.RECONNECT) {
                if (reconnect != null) return null
                return Task(this, kind, workRevision, pageRevision, isCurrent).also { reconnect = it }
            }
            if (foreground != null) return null
            val now = nanoTime()
            if (lastFailure?.blocks(kind, workRevision, pageRevision, now) == true) return null
            when (kind) {
                KindEnum.MATCH -> {
                    if (lastMatch?.blocks(kind, workRevision, pageRevision, now) == true) return null
                    lastMatch = Attempt(kind, workRevision, pageRevision, now)
                }

                KindEnum.FATAL -> if (pageRevision != null && pageRevision == handledFatalPage) return null
                KindEnum.CONCEDE, KindEnum.SETTLEMENT -> if (handledRecovery == (workRevision to pageRevision)) return null
                else -> Unit
            }
            return Task(this, kind, workRevision, pageRevision, isCurrent).also { foreground = it }
        }
    }

    @Synchronized
    fun cancel() {
        foreground = null
        reconnect = null
        lastFailure = null
    }

    private fun owns(task: Task): Boolean = foreground === task || reconnect === task

    private data class Attempt(val kind: KindEnum, val workRevision: Long, val pageRevision: Long?, val time: Long) {
        fun blocks(kind: KindEnum, work: Long, page: Long?, now: Long): Boolean =
            this.kind == kind && workRevision == work && pageRevision == page &&
                    now - time < TimeUnit.MILLISECONDS.toNanos(MATCH_RETRY_MILLIS)
    }

    @Synchronized
    private fun complete(task: Task, success: Boolean?) {
        if (reconnect === task) reconnect = null
        if (foreground !== task) return
        foreground = null
        if (success == false) lastFailure = Attempt(task.kind, task.workRevision, task.pageRevision, nanoTime())
        if (success != true) return
        when (task.kind) {
            KindEnum.FATAL -> handledFatalPage = task.pageRevision
            KindEnum.CONCEDE, KindEnum.SETTLEMENT -> handledRecovery = task.workRevision to task.pageRevision
            else -> Unit
        }
    }

    class Task internal constructor(
        private val workflow: GameWorkflow,
        val kind: KindEnum,
        val workRevision: Long,
        val pageRevision: Long?,
        private val scopeIsCurrent: () -> Boolean,
    ) {
        fun isCurrent(): Boolean = workflow.owns(this) && scopeIsCurrent() && workflow.owns(this)

        fun checkCurrent() {
            if (Thread.currentThread().isInterrupted || !isCurrent()) throw CancellationException("游戏任务已取消")
        }

        fun finish(success: Boolean = true) = workflow.complete(this, success.takeIf { isCurrent() })

        fun cancel() = workflow.complete(this, null)
    }

    companion object {
        const val MATCH_RETRY_MILLIS = 1_000L
        const val RECONNECT_RETRY_MILLIS = 2_000L

        fun next(
            gameplay: Boolean = false,
            recovery: GameplayTakeover.RecoveryEnum? = null,
            admitted: Boolean = false,
            ended: Boolean = false,
            fatal: Boolean = false,
            enteringGame: Boolean = false,
            cancelMatching: Boolean = false,
            canPoll: Boolean = false,
            needsEntry: Boolean = false,
            readyForMatch: Boolean = false,
        ): KindEnum? = when {
            gameplay -> when (recovery) {
                GameplayTakeover.RecoveryEnum.CONCEDE -> KindEnum.CONCEDE
                GameplayTakeover.RecoveryEnum.SETTLEMENT -> KindEnum.SETTLEMENT
                null -> KindEnum.SETTLEMENT.takeIf { admitted && ended }
            }

            fatal -> KindEnum.FATAL
            enteringGame -> null
            cancelMatching -> KindEnum.CANCEL_MATCH
            canPoll && needsEntry -> KindEnum.ENTRY
            canPoll && readyForMatch -> KindEnum.MATCH
            else -> null
        }
    }
}
