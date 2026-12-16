package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.automation.DiskLogReserve
import club.xiaojiawei.hs.automation.GameLogReader
import club.xiaojiawei.hs.app.consts.GAME_WAR_LOG_NAME
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.interfaces.closer.ScheduledCloser
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.status.GameStatisticsState
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.plugin.DesktopPluginService
import club.xiaojiawei.hs.app.plugin.StrategyRunPlan
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.config.LISTEN_LOG_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.core.ObservedGameTracker
import club.xiaojiawei.hs.sdk.RunModeEnum
import club.xiaojiawei.hs.runtime.PowerLogDiagnostics
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.nio.file.Path
import java.util.concurrent.CompletionStage
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.api.OptionsSnapshot
import club.xiaojiawei.hs.api.ChoiceStatusEnum

/**
 * 调度当前日志观测，隔离读取、策略通知与对局后处理异常。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object GameObservationService : ScheduledCloser {
    @Volatile
    private var reader: GameObservationReader? = null
    private var pausedMemoryReader: GameObservationReader? = null
    private var scheduled: ScheduledFuture<*>? = null
    private val lifecycle = ObservedGameTracker<StrategyRunPlan>(isBattlegrounds = { it?.mode == RunModeEnum.BACON })
    @Volatile
    private var completedGame: ObservedGameTracker.GameKey? = null
    internal val gameplayScreen = GameplayScreen {
        suspendIdentity()
        if (reader != null) DesktopPluginService.inputUnavailable()
        GameStatisticsState.accept(lifecycle.unavailable())
    }
    private fun gameplayScreenRevision(): Long? = gameplayScreen.revision
    private val gameplayRecovery = GameplayRecoveryCoordinator(
        screen = ::gameplayScreenRevision,
        workRevision = { WorkAccountCoordinator.revision },
    )
    private var recovering = false
    private var launchCompleted = false
    private var restartRevision: Long? = null
    private var previousSource: Path? = null

    @Volatile
    private var resolvedIdentity = LocalPlayerResolver.Resolution(null, null, null, "等待对局日志")
    val localIdentity: LocalPlayerResolver.Resolution get() = resolvedIdentity

    val latest: GameLogReader.Observation?
        @Synchronized get() = if (recovering) null else reader?.latest

    @Synchronized
    fun beginRestart(): CompletionStage<Void> {
        val attempt = WorkAccountCoordinator.revision
        recovering = true
        launchCompleted = false
        restartRevision = attempt
        previousSource = GameUtil.getLatestLogDir()?.toPath()?.resolve(GAME_WAR_LOG_NAME)?.toAbsolutePath()?.normalize()
        suspendIdentity()
        lifecycle.unavailable()
        return DesktopPluginService.suspendInput(attempt)
    }

    @Synchronized
    fun restartLaunched() {
        if (restartRevision == WorkAccountCoordinator.revision && WorkRuleListener.working) launchCompleted = true
    }

    init {
        TaskManager.addTask(this)
    }

    @Synchronized
    fun start() {
        stopAll()
        if (!WorkRuleListener.working) return
        val retained = pausedMemoryReader
        pausedMemoryReader = null
        val owner = if (ScriptStatus.gameLogMode == GameLogModeEnum.MEMORY && retained != null) retained else {
            retained?.close()
            GameObservationReader(memory = ScriptStatus.gameLogMode == GameLogModeEnum.MEMORY)
        }
        Mode.reset()
        reader = owner
        DesktopPluginService.start()
        val poll = observationPoll(this, owner, { reader }, ::readCycle, ::publishCycle, ::onPollFailure)
        scheduled = LISTEN_LOG_THREAD_POOL.scheduleWithFixedDelay(poll, 0, 100, TimeUnit.MILLISECONDS)
    }

    private data class Cycle(
        val owner: GameObservationReader, val observation: GameLogReader.Observation,
        val screen: GameplayScreen.Position,
        val plan: StrategyRunPlan? = null,
        val restartReady: Boolean = false,
        val capacityReached: Path? = null,
    )

    private fun onPollFailure(failure: Throwable) {
        suspendIdentity()
        try {
            gameplayRecovery.unavailable()
            DesktopPluginService.inputUnavailable()
        } catch (cleanup: Throwable) {
            if (cleanup !== failure) failure.addSuppressed(cleanup)
        }
        log.error(failure) { "游戏日志观测失败，跳过本次观测" }
    }

    private fun readCycle(current: GameObservationReader): Cycle? {
        if (!WorkRuleListener.working) {
            stopAll()
            return null
        }
        val logs = current.poll()
        val screen = gameplayScreen.position
        val result = logs.result
        if (logs.destroyed) {
            val task = WorkAccountCoordinator.task { reader === current }
            LISTEN_LOG_THREAD_POOL.schedule({
                task.run {
                    if (!GameUtil.isAliveOfGame()) {
                        log.info { "检测到游戏关闭，准备重启游戏" }
                        Core.restart()
                    }
                }
            }, 2, TimeUnit.SECONDS)
        }
        current.powerPath?.takeIf(GameLogCapacity.disk::exhausted)?.let { path ->
            gameplayRecovery.unavailable()
            DesktopPluginService.inputUnavailable()
            return Cycle(current, logs, screen, capacityReached = path)
        }
        if (result == null) return Cycle(current, logs, screen)
        val restartReady = if (recovering) {
            val snapshot = result.frame.snapshot
            val player = result.logIdentity.observationPlayerId
            val actionsReady = snapshot.syncStatus == SyncStatusEnum.ENDED ||
                    snapshot.currentPlayerId != player || snapshot.step != "MAIN_ACTION" ||
                    snapshot.options.availability == OptionsSnapshot.AvailabilityEnum.AVAILABLE ||
                    snapshot.choices.values.any { it.playerId == player && it.status == ChoiceStatusEnum.OFFERED }
            launchCompleted && restartRevision == WorkAccountCoordinator.revision && current.powerPath != previousSource &&
                    actionsReady && result.caughtUp && player != null &&
                    (result.frame.decisionReady || snapshot.syncStatus == SyncStatusEnum.ENDED)
        } else false
        val plan = try {
            val selected = DesktopPluginService.currentSelection
            observationStrategyPlan(selected, UnifiedStrategyManager.activePlan) {
                UnifiedStrategyManager.effectivePlan()
            }
        } catch (failure: Throwable) {
            log.error(failure) { "读取策略计划失败" }
            null
        }
        return Cycle(current, logs, screen, plan, restartReady)
    }

    private fun publishCycle(cycle: Cycle) {
        cycle.capacityReached?.let { path ->
            if (Core.restarting) return
            fun checkAllowed() {
                if (reader !== cycle.owner || !WorkRuleListener.working ||
                    Thread.currentThread().isInterrupted
                ) throw CancellationException("磁盘日志写满恢复已取消")
            }
            try {
                checkAllowed()
                DiskLogReserve.restartExhausted(path.toString()) {
                    checkAllowed()
                    Core.restart(sync = true)
                }
            } catch (cancelled: CancellationException) {
                log.info { cancelled.message.orEmpty() }
            }
            return
        }
        // 桥接通知只更新宿主授权条件并向协调器提交任务。
        // 通知与启动、停止操作保持原子性，避免读取器被替换后，
        // 旧轮询重新发布已经失效的就绪状态。
        var update: ObservedGameTracker.Update<StrategyRunPlan>? = null
        val screen = cycle.screen
        if (!publishCurrentObservation(this, cycle.owner, { reader }) {
                synchronized(gameplayScreen) {
                    if (gameplayScreen.position != screen) return@synchronized
                    val observation = cycle.observation
                    observation.result?.let { result ->
                        PowerLogDiagnostics.report(
                            result.frame,
                            result.sourceDiagnostics,
                            cycle.owner.powerPath?.toString() ?: "内存 Power.log",
                            inCurrentGame = observation.sources.powerFromScreen && screen.inGame,
                        )
                    }
                    update = publishGameplay(cycle)
                }
            }) return
        // 完成回调可能暂停所有任务，因此在服务监视锁之外调用。
        val current = { reader === cycle.owner && screen == gameplayScreen.position }
        val observed = update ?: return
        try {
            GameStatisticsState.accept(observed) {
                current() || observed.completed != null && reader === cycle.owner
            }
        } catch (failure: Throwable) {
            log.error(failure) { "对局统计处理失败" }
        }
        try {
            observed.completed?.let { game ->
                if (game.plan == null || cycle.observation.result == null) return@let
                gameplayRecovery.completeGame {
                    current() && completedGame == game.key && WorkRuleListener.working &&
                            Mode.currMode == ModeEnum.GAMEPLAY && Mode.nextMode == null
                }
            }
        } catch (failure: Throwable) {
            log.error(failure) { "对局结束导航失败" }
        }
    }

    private fun publishGameplay(cycle: Cycle): ObservedGameTracker.Update<StrategyRunPlan> {
        val result = cycle.observation.result
        val allowed = gameplayRecovery.update(cycle.observation, cycle.screen.revision) {
            reader === cycle.owner && WorkRuleListener.working && gameplayScreen.position == cycle.screen
        }
        if (!allowed || !cycle.screen.inGame || result == null || recovering && !cycle.restartReady) {
            suspendIdentity()
            DesktopPluginService.inputUnavailable()
            return result?.let { lifecycle.finishIfTracked(it.frame, it.caughtUp, it.logIdentity) }
                ?: lifecycle.unavailable()
        }
        resolvedIdentity = result.logIdentity
        DesktopPluginService.observe(result.frame, result.logIdentity, result.caughtUp)
        if (recovering) {
            recovering = false
            Core.finishRestart()
            DesktopPluginService.resumeInput(checkNotNull(restartRevision))
            restartRevision = null
        }
        gameplayRecovery.resumeIfSuspended()
        val update = lifecycle.observe(result.frame, result.caughtUp, result.logIdentity, cycle.plan)
        if (result.frame.snapshot.syncStatus == SyncStatusEnum.ENDED) {
            update.completed?.let { completedGame = it.key }
        } else completedGame = null
        return update
    }

    private fun suspendIdentity() {
        completedGame = null
        resolvedIdentity = resolvedIdentity.copy(
            playerId = null, observationPlayerId = null, reason = "日志暂不可用，等待当前日志中的我方身份"
        )
    }

    @Synchronized
    override fun stopAll() {
        gameplayRecovery.close()
        recovering = false
        launchCompleted = false
        restartRevision = null
        previousSource = null
        Core.finishRestart()
        DesktopPluginService.pause()
        scheduled?.cancel(false)
        scheduled = null
        val previous = reader
        reader = null
        suspendIdentity()
        if (previous != null && PauseStatus.isPause && ScriptStatus.gameLogMode == GameLogModeEnum.MEMORY) {
            pausedMemoryReader?.close()
            previous.pause()
            pausedMemoryReader = previous
        } else previous?.close()
        GameStatisticsState.accept(lifecycle.unavailable())
    }
}

/**
 * 未选择策略时继续观测；已选择策略仍须解析有效计划。
 */
internal fun observationStrategyPlan(
    selected: DesktopPluginService.Selection?, active: StrategyRunPlan?, effective: () -> StrategyRunPlan,
): StrategyRunPlan? {
    if (selected == null) return null
    return (active ?: effective())
        .takeIf { it.strategy.pluginId == selected.pluginId && it.strategy.factoryId == selected.factoryId }
}
