package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.automation.GameWorkflow
import club.xiaojiawei.hs.automation.GameplayRecoveryFlow
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException

/**
 * 无法接管当前对局时认输并推进结算界面
 * @author 肖嘉威
 * @date 2026/11/22 15:53
 */
internal class GameRecoveryNavigation(
    private val input: DesktopInput = NativeDesktopInput(),
    private val menu: () -> ConcedeMenuCheck = { OpenCvConcedeMenuCheck() },
    private val execute: (Runnable) -> Unit = { EXTRA_THREAD_POOL.execute(it) },
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    @Volatile
    private var cancelled = false
    private val recovery = GameplayRecoveryFlow(nanoTime, sleep)
    private var task: FutureTask<Unit>? = null
    private var ownership: GameWorkflow.Task? = null

    /**
     * 调用方已撤销策略输入。isCurrent 在该次对局离场、切换来源或暂停时失效。
     */
    fun start(
        isCurrent: () -> Boolean, ended: () -> Boolean,
        ownership: GameWorkflow.Task? = null, onFailure: (String) -> Unit,
    ) = schedule(isCurrent, ended, ownership, onFailure)

    fun startSettlement(
        isCurrent: () -> Boolean, ownership: GameWorkflow.Task? = null,
        onFailure: (String) -> Unit,
    ) = schedule(isCurrent, null, ownership, onFailure)

    private fun schedule(
        isCurrent: () -> Boolean,
        ended: (() -> Boolean)?,
        ownership: GameWorkflow.Task?,
        onFailure: (String) -> Unit
    ) {
        fun active() = !cancelled && (ownership?.isCurrent() ?: isCurrent())
        val work = synchronized(this) {
            if (cancelled || task != null) return
            this.ownership = ownership
            FutureTask<Unit> {
                var success = false
                try {
                    recover(::active, ended)
                    success = true
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    if (active()) onFailure("对局恢复被中断")
                } catch (failure: Exception) {
                    if (active()) onFailure(failure.message ?: failure.javaClass.simpleName)
                } finally {
                    ownership?.finish(success)
                }
            }.also { task = it }
        }
        try {
            execute(work)
        } catch (failure: RejectedExecutionException) {
            try {
                if (active()) onFailure("无法启动对局恢复：${failure.message}")
            } finally {
                ownership?.cancel()
            }
        }
    }

    @Synchronized
    fun cancelBeforeConcede(): Boolean {
        if (!recovery.cancelBeforeConcede()) return false
        cancel()
        return true
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        ownership?.cancel()
        recovery.cancel()
        task?.cancel(true)
    }

    private fun recover(active: () -> Boolean, ended: (() -> Boolean)?) {
        if (!active()) return
        recovery.run(
            active, ended,
            concede = { checkPlaying, beforeSubmit ->
                input.exclusive {
                    input.awaitResponse(checkPlaying)
                    val generation = input.responseGeneration
                    fun checkConcede() {
                        checkPlaying()
                        check(input.responseAvailable && input.responseGeneration == generation) { "投降期间游戏响应状态已改变" }
                    }
                    checkConcede()
                    val geometry = checkNotNull(input.geometry()) { "投降时无法读取游戏窗口" }
                    ConcedeMenuFlow.submit(
                        input,
                        geometry,
                        menu,
                        ::checkConcede,
                        beforeSubmit = beforeSubmit,
                    ) { log.info { "已点击认输按钮，等待对局结束" } }
                }
            },
            settle = { current, checkCurrent, deadline ->
                val navigator = EndedGameNavigator(current, input)
                navigator.arm()
                GameplayRecoveryFlow.waitForSettlement(
                    current,
                    checkCurrent,
                    deadline,
                    navigator::tick,
                    nanoTime,
                    sleep
                )
            },
        )
    }
}
