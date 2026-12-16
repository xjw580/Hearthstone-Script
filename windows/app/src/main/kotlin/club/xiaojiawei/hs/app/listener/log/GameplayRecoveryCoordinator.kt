package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.plugin.DesktopPluginService
import club.xiaojiawei.hs.automation.GameWorkflow
import club.xiaojiawei.hs.automation.GameLogReader
import club.xiaojiawei.hs.runtime.GameplayTakeover
import java.util.concurrent.CompletionStage

/**
 * 按当前界面、客户端参赛记录及对局进度决定接管、结算或投降。
 * @author 肖嘉威
 * @date 2026/11/22 15:56
 */
internal class GameplayRecoveryCoordinator(
    private val screen: () -> Long?,
    private val workRevision: () -> Long,
    private val automatic: () -> Boolean = { DesktopPluginService.automaticRecoveryAllowed },
    private val suspendInput: (Long) -> CompletionStage<Void> = DesktopPluginService::suspendInput,
    private val resumeInput: (Long) -> Unit = DesktopPluginService::resumeInput,
    private val navigation: () -> GameRecoveryNavigation = { GameRecoveryNavigation() },
) {
    private val workflow = GameWorkflow()
    private val takeover = GameplayTakeover(
        screen = screen,
        automatic = automatic,
        recoveryActive = { recovery != null },
        cancelBeforeConcede = ::cancelBeforeConcede,
        cancelRecovery = ::cancelRecovery,
    )
    private var suspendedRevision: Long? = null

    private data class Recovery(val navigation: GameRecoveryNavigation, val task: GameWorkflow.Task)

    @Volatile
    private var recovery: Recovery? = null

    @Synchronized
    fun update(
        observation: GameLogReader.Observation, revision: Long?, isCurrent: () -> Boolean,
    ): Boolean {
        val result = observation.update(takeover, revision, isCurrent)
        GameWorkflow.next(gameplay = revision != null, recovery = result.recovery)?.let {
            startRecovery(checkNotNull(revision), it) { isCurrent() && automatic() }
        }
        return result.admitted
    }

    @Synchronized
    fun unavailable() = takeover.unavailable()

    @Synchronized
    fun completeGame(isCurrent: () -> Boolean) {
        val revision = screen() ?: return
        val kind = GameWorkflow.next(gameplay = true, admitted = true, ended = true) ?: return
        startRecovery(revision, kind, isCurrent)
    }

    private fun startRecovery(
        revision: Long, kind: GameWorkflow.KindEnum, isCurrent: () -> Boolean,
    ) {
        if (recovery != null) return
        val attempt = workRevision()
        val task = workflow.begin(kind, attempt, revision) {
            screen() == revision && workRevision() == attempt && isCurrent()
        } ?: return
        val work = try {
            navigation()
        } catch (failure: RuntimeException) {
            task.cancel()
            throw failure
        }
        recovery = Recovery(work, task)
        val onFailure = { message: String -> log.warn { "对局恢复停止：$message" } }
        if (kind == GameWorkflow.KindEnum.SETTLEMENT) {
            work.startSettlement(task::isCurrent, task, onFailure)
            return
        }
        suspendedRevision = attempt
        suspendInput(attempt).whenComplete { _, failure ->
            if (!task.isCurrent()) return@whenComplete
            if (failure != null) {
                log.error(failure) { "撤销策略输入失败，停止对局恢复" }
                task.cancel()
            } else {
                if (takeover.ended) work.startSettlement(task::isCurrent, task, onFailure)
                else {
                    log.info { "当前本方对局缺少接管信息，准备投降" }
                    work.start(task::isCurrent, { takeover.ended }, task, onFailure)
                }
            }
        }
    }

    @Synchronized
    fun resumeIfSuspended() {
        val attempt = suspendedRevision ?: return
        if (takeover.canResumeSuspended()) {
            suspendedRevision = null
            resumeInput(attempt)
        }
    }

    private fun cancelBeforeConcede(): Boolean {
        val work = checkNotNull(recovery)
        if (!work.navigation.cancelBeforeConcede()) return false
        work.task.cancel()
        recovery = null
        return true
    }

    private fun cancelRecovery() {
        val previous = recovery
        recovery = null
        previous?.let {
            it.task.cancel()
            it.navigation.cancel()
        }
    }

    @Synchronized
    fun close() {
        takeover.close()
        workflow.cancel()
        suspendedRevision = null
    }
}
