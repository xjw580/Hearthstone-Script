package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.auth.AuthErrorCodeEnum
import club.xiaojiawei.hs.app.auth.AuthException
import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.GameStartupModeEnum
import club.xiaojiawei.hs.app.interfaces.closer.ScheduledCloser
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import java.util.concurrent.ScheduledFuture

/**
 * @author 肖嘉威
 * @date 2023/7/5 14:37
 */
abstract class AbstractStarter : ScheduledCloser {

    private var nextStarter: AbstractStarter? = null

    var prevStarter: AbstractStarter? = null
        private set

    @Volatile
    private var activeTask: StarterTask? = null
    private var scheduledFuture: ScheduledFuture<*>? = null

    fun start() = start(null, ConfigExUtil.getGameStartupMode()) { true }

    internal fun start(attempt: Long) =
        start(attempt, ConfigExUtil.getGameStartupMode(), WorkAccountCoordinator.task(attempt).isCurrent)

    private fun start(attempt: Long?, startupMode: GameStartupModeEnum, canStart: () -> Boolean) {
        val task = synchronized(this) {
            if (!canStart()) return
            StarterTask(attempt, startupMode).also {
                activeTask = it
                cancelScheduled()
            }
        }
        task.execution.run {
            log.info { "执行【${javaClass.simpleName}】" }
            execStart(task)
        }
    }

    fun setNextStarter(nextStarter: AbstractStarter?): AbstractStarter {
        return nextStarter?.also {
            this.nextStarter?.prevStarter = null
            this.nextStarter = it
            it.prevStarter = this
        } ?: this
    }

    fun getNextStarter(): AbstractStarter? {
        return nextStarter
    }

    private fun cancelScheduled() {
        scheduledFuture?.cancel(true)
        scheduledFuture = null
    }

    protected abstract fun execStart(task: StarterTask)

    protected inner class StarterTask internal constructor(
        val attempt: Long?,
        val startupMode: GameStartupModeEnum,
    ) {
        val startWithoutBattleNet = startupMode == GameStartupModeEnum.WITHOUT_BATTLE_NET
        val ownsNode: Boolean get() = activeTask === this
        val execution = if (attempt != null) WorkAccountCoordinator.task(attempt) { ownsNode }
        else AutomationTask({ ownsNode }, ::reportFailure)
        private var advancing = false

        fun schedule(create: () -> ScheduledFuture<*>) {
            synchronized(this@AbstractStarter) {
                if (advancing || !execution.isCurrent()) return
                cancelScheduled()
                scheduledFuture = create()
            }
        }

        fun next() = advance(nextStarter)

        fun restart() = advance(generateSequence(this@AbstractStarter) { it.prevStarter }.last())

        private fun advance(starter: AbstractStarter?) {
            synchronized(this@AbstractStarter) {
                if (advancing || !execution.isCurrent()) return
                advancing = true
                cancelScheduled()
                if (starter != null) EXTRA_THREAD_POOL.execute {
                    starter.start(
                        attempt,
                        startupMode,
                        execution.isCurrent
                    )
                }
            }
        }

        private fun reportFailure(failure: Throwable) {
            synchronized(this@AbstractStarter) {
                if (!ownsNode) return
                cancelScheduled()
            }
            log.warn(failure) { "${this@AbstractStarter.javaClass.simpleName}执行失败" }
            if ((failure as? AuthException)?.code != AuthErrorCodeEnum.SESSION_EXPIRED) {
                SystemUtil.notice(failure.message ?: "启动操作失败")
            }
        }
    }

    @Synchronized
    override fun stopAll() {
        activeTask = null
        cancelScheduled()
    }

}
