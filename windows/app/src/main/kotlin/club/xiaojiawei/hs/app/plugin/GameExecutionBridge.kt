package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.utils.getBoolean
import club.xiaojiawei.hs.automation.ActionOptions
import club.xiaojiawei.hs.automation.ActionVisualEvidence
import club.xiaojiawei.hs.automation.GameObservationPublication
import club.xiaojiawei.hs.automation.GamePresentationTiming
import club.xiaojiawei.hs.automation.TurnReadiness
import club.xiaojiawei.hs.automation.advance
import club.xiaojiawei.hs.core.ActionLogTracker
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.runtime.*
import club.xiaojiawei.hs.sdk.*
import java.io.Closeable
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.util.concurrent.*

/**
 * 将当前日志观测与动作反馈交给策略会话，物理输入异常按原原因上报。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GameExecutionBridge(
    factory: StrategyFactory,
    config: PluginContext,
    platform: ((VisualObservation, Long) -> Unit) -> GameExecutionPlatform,
    private val clock: Clock = Clock.systemUTC(),
    private val defaultConfirmationTimeout: () -> Duration = { Duration.ofSeconds(3) },
    private val defaultConfirmation: (ConfirmationOperationEnum) -> ConfirmationOptions = {
        ConfirmationOptions(
            true,
            false
        )
    },
    private val visualConfirmations: VisualConfirmationFactory = VisualConfirmationFactory { _, _ ->
        throw UnsupportedOperationException("宿主未提供视觉确认")
    },
    private val requestGate: DesktopRequestGate = DesktopRequestGate(),
    private val operationConfirmationTimeout: ((ConfirmationOperationEnum) -> Duration)? = null,
    surrender: SurrenderPolicy? = null,
    selectionReadiness: (ConfirmationOperationEnum) -> InteractionOptions = {
        InteractionOptions(sourceReadiness = InputReadinessPolicyEnum.IGNORE)
    },
) {
    private val feedback = ActionLogTracker()
    private val publication = GameObservationPublication()
    private var latestLog: LogObservation? = null
    private val latestFrame get() = latestLog?.frame
    private var running = false
    private var inputReady = true
    @Volatile
    private var responseFailed = false
    private var closed = false
    private var closeResult: CompletionStage<Void>? = null
    private var identityMessage = "等待本方玩家身份"
    private val platform = platform { visual, revision ->
        synchronized(this) {
            if (!closed && publication.observeVisual(visual, revision)) {
                publishObservation()
            }
        }
    }
    private val presentation = GamePresentationTiming(this.platform::presentationDelay)
    private val executor = this.platform.createExecutor(
        ::registerBeforeInput, ::startLogTracking, ::inputSent, ::inputFailed, ::whileEndTurnPending
    )
    private val coordinator = GameStrategyCoordinator(
        factory, config, clock, null, executor,
        GameObservationPublication.interactionObserver(this.platform::watch), surrender,
    )
    private val confirmationWorker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "action-confirmation").apply { isDaemon = true }
    }
    private val choiceReadinessWorker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "choice-readiness").apply { isDaemon = true }
    }
    private val turnReadiness = TurnReadiness { selectionReadiness(ConfirmationOperationEnum.TURN_START) }
    private val choiceReadiness = ChoiceReadinessGate(
        options = selectionReadiness,
        prepareVisual = { target, checkCancelled ->
            visualConfirmations.prepare(
                VisualTarget(
                    target.operation,
                    candidateCount = target.candidateCount,
                    sourceCardId = target.sourceCardId,
                    firstModel = target.firstModel,
                ),
                checkCancelled,
            )
        },
        report = { target, choice, message ->
            if (target.operation.visualLogSetting.getBoolean()) {
                ChoiceReadinessGate.logReadiness(target, choice, message)
            }
        },
    )
    private var activeConfirmation: PendingConfirmation? = null
    private val suspendedConfirmations = linkedMapOf<String, PendingConfirmation>()

    private data class LogObservation(
        val frame: GameLogSession.Frame,
        val identity: LocalPlayerResolver.Resolution,
        val caughtUp: Boolean,
    )

    private class PendingConfirmation(
        val dispatch: DispatchContext,
        val flow: ConfirmationFlow,
        val visual: VisualConfirmation?,
        val permit: Closeable,
        logTimeout: Duration,
    ) {
        val state = ActionConfirmationState(dispatch, flow, logTimeout)
        val suspendedForChoice get() = state.suspendedForChoice
        private var released = false
        fun releaseInput() {
            if (!released) {
                released = true
                state.stopEndTurnRetry()
                permit.close()
            }
        }
    }

    init {
        coordinator.pauseAsync()
        confirmationWorker.scheduleWithFixedDelay(
            ::checkConfirmation, ActionConfirmationState.POLL_MILLIS, ActionConfirmationState.POLL_MILLIS, TimeUnit.MILLISECONDS,
        )
        choiceReadinessWorker.scheduleWithFixedDelay(::checkChoiceReadiness, 0, 33, TimeUnit.MILLISECONDS)
    }

    val status: GameStrategyCoordinator.Status get() = coordinator.status()
    val detail: String
        get() = status.failure()?.message ?: synchronized(this) {
            when (activeConfirmation?.flow?.stage) {
                ConfirmationFlow.StageEnum.VISUAL -> "等待视觉确认"
                ConfirmationFlow.StageEnum.LOG -> "等待日志确认"
                else -> if (status.playerId == null) identityMessage
                else choiceReadiness.detail ?: turnReadiness.detail ?: status.detail()
            }
        }
    val pendingAction: GameStrategyCoordinator.PendingAction? get() = status.pendingAction()
    val confirmation: ActionLogTracker.Confirmation? get() = feedback.result().orElse(null)

    @Synchronized
    fun requestDecision() {
        if (choiceReadiness.retryRejected()) publishObservation()
        coordinator.requestDecision()
    }

    @Synchronized
    fun start() {
        inputReady = pollInputReady()
        running = true
        publishObservation()
        coordinator.resume()
    }

    @Synchronized
    fun observe(frame: GameLogSession.Frame, identity: LocalPlayerResolver.Resolution, caughtUp: Boolean = true) {
        if (closed) return
        val previous = latestFrame?.snapshot?.version
        val next = frame.snapshot.version
        val localPlayEnded = identity.hasEnded(frame.snapshot)
        val confirmingConcede = confirmingConcede(frame.snapshot)
        if (previous != null && (previous.sessionId != next.sessionId || previous.epoch != next.epoch) ||
            (localPlayEnded || frame.snapshot.syncStatus == SyncStatusEnum.ENDED) && !confirmingConcede
        ) {
            feedback.cancel("对局结束或观测已进入新对局")
            feedback.clear()
            clearConfirmation()
        }
        val observation = LogObservation(frame, identity, caughtUp)
        latestLog = observation
        identityMessage = identity.reason
        feedback.observe(frame, clock.instant())
        val readiness = readiness(observation, localPlayEnded)
        publication.observeLog(frame, readiness, caughtUp, platform::update)
        publishObservation(frame, readiness)
        advanceConfirmation()
    }

    private fun publishObservation() {
        val log = latestLog ?: return
        publishObservation(log.frame, readiness(log, log.identity.hasEnded(log.frame.snapshot)))
    }

    private fun readiness(log: LogObservation, playerFinished: Boolean) = GameObservationPublication.readiness(
        log.frame,
        log.identity,
        log.caughtUp,
        observationAvailable = true,
        inputAllowed = running && inputReady,
        presentationReady = presentation.ready(log.frame.snapshot, clock.instant()),
        playerFinished = playerFinished,
        retainFinishedPlayer = confirmingConcede(log.frame.snapshot),
    )

    private fun confirmingConcede(snapshot: GameSnapshot): Boolean {
        val dispatch = activeConfirmation?.dispatch
        return GameObservationPublication.retainsConcede(
            dispatch?.action(), dispatch?.sourceObservation?.snapshot?.version, snapshot.version,
        )
    }

    private fun publishObservation(frame: GameLogSession.Frame, readiness: GameObservationPublication.Readiness) {
        val choiceReady = choiceReadiness.observe(frame.snapshot, readiness.decisionPlayerId, readiness.decisionReady, running)
        val ready = turnReadiness.observe(
            frame.snapshot, readiness.decisionPlayerId, readiness.decisionReady && choiceReady,
        )
        coordinator.observe(
            publication.observation(
                frame,
                ready,
                readiness.decisionPlayerId,
                executor.mulliganInput,
                readiness
            ),
            readiness.observationPlayerId,
        )
    }

    private fun checkChoiceReadiness() {
        if (choiceReadiness.poll() || turnReadiness.poll(platform::readySource)) synchronized(this) {
            if (!closed && running) publishObservation()
        }
        if (!turnReadiness.waiting) platform.stopTurnObservation()
    }

    @Synchronized
    private fun startLogTracking(dispatch: DispatchContext) {
        val pending = activeConfirmation?.takeIf { it.dispatch === dispatch }
            ?: throw ConfirmationRejected("动作确认已结束")
        val frame = checkNotNull(latestFrame)
        val player = dispatch.decisionContext().playerId
        val registration = when (ActionOptions.logTracking(dispatch.action(), pending.flow.options)) {
            ActionOptions.LogTrackingEnum.CONFIRMATION ->
                feedback.begin(dispatch.actionId(), dispatch.action(), frame, player)

            ActionOptions.LogTrackingEnum.ACCEPTANCE ->
                feedback.beginAcceptance(dispatch.actionId(), dispatch.action(), frame, player)

            ActionOptions.LogTrackingEnum.NONE -> {
                feedback.clear()
                return
            }
        }
        if (registration.status == ActionLogTracker.StatusEnum.UNSUPPORTED) throw ConfirmationRejected(registration.reason)
    }

    @Synchronized
    private fun whileEndTurnPending(dispatch: DispatchContext, check: (ActionConfirmationState) -> Unit): Boolean {
        val pending = activeConfirmation?.takeIf { it.dispatch === dispatch } ?: return false
        if (!running || !inputReady || !pending.state.canRetryEndTurn(feedback.result().orElse(null))) {
            pending.state.stopEndTurnRetry()
            return false
        }
        check(pending.state)
        return true
    }

    private fun registerBeforeInput(dispatch: DispatchContext): VisualConfirmation? {
        val permit = requestGate.acquire {
            dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
        }
        var visual: VisualConfirmation? = null
        try {
            val snapshot = dispatch.latestObservation().snapshot
            val action = dispatch.action()
            val operation =
                ConfirmationOperationEnum.of(action, snapshot, dispatch.decisionContext().playerId)
            val requested = ActionOptions.executionConfirmation(action, snapshot.gameType, operation, dispatch.confirmation) {
                defaultConfirmation(operation)
            }
            val options = ActionOptions.prepareConfirmation(requested, prepareVisual = {
                val target = VisualTarget(
                    operation,
                    variant = (action as? GameAction.SendEmote)?.emote?.name,
                    powerAnchor = ActionVisualEvidence.powerAnchor(
                        operation, action, snapshot, dispatch.decisionContext().playerId,
                    ),
                )
                visual = visualConfirmations.prepare(target) {
                    dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                }
            }, warn = { reason ->
                log.warn(marker = actionLogMarker) { "actionId=${dispatch.actionId()}，操作=$operation，$reason" }
            })
            synchronized(this) {
                dispatch.decisionContext().cancellation.throwIfCancelled()
                activeConfirmation = PendingConfirmation(
                    dispatch,
                    ConfirmationFlow(dispatch.actionId(), options, logFirst = false), visual, permit,
                    dispatch.confirmationTimeout() ?: operationConfirmationTimeout?.invoke(operation)
                    ?: defaultConfirmationTimeout()
                )
            }
            return visual
        } catch (failure: Throwable) {
            try {
                visual?.close()
            } finally {
                permit.close()
            }
            if (failure is IOException || failure is UnsupportedOperationException)
                throw ConfirmationRejected(failure.message.orEmpty(), failure)
            throw failure
        }
    }

    /**
     * 输入完成后立即检查视觉证据，再进入日志确认。
     */
    private fun inputSent(dispatch: DispatchContext, submittedTargets: Int?) {
        val pending = synchronized(this) {
            if (dispatch.action() is GameAction.Mulligan) {
                publishObservation()
            }
            activeConfirmation?.takeIf { it.dispatch === dispatch }
        } ?: return
        val sample = sampleVisual {
            pending.visual?.inputCompleted(clock.instant())
            pending.visual?.poll() == true
        }
        synchronized(this) {
            if (activeConfirmation !== pending) return
            if (!GameObservationPublication.isCurrentAction(dispatch)) throw CancellationException("确认请求已取消")
            pending.state.inputSent(clock.instant(), submittedTargets)
            advanceConfirmation(pending, sample)
        }
    }

    private inline fun sampleVisual(sample: () -> Boolean): Result<Boolean> = try {
        Result.success(sample())
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    private fun pollInputReady(): Boolean = try {
        platform.inputReady().also { responseFailed = false }
    } catch (failure: Exception) {
        if (!responseFailed) log.warn(failure, actionLogMarker) { "游戏输入就绪检查失败，等待下次检查" }
        responseFailed = true
        false
    }

    private fun checkConfirmation() {
        if (synchronized(this) { running && !closed }) {
            val ready = pollInputReady()
            synchronized(this) {
                if (running && !closed && ready != inputReady) {
                    inputReady = ready
                    publishObservation()
                    if (ready) coordinator.requestDecision()
                }
            }
        }
        val pending = synchronized(this) {
            (listOfNotNull(activeConfirmation) + suspendedConfirmations.values)
                .filter { it.flow.stage != ConfirmationFlow.StageEnum.INPUT }
        }
        pending.forEach { confirmation ->
            val sample = sampleVisual {
                confirmation.flow.stage == ConfirmationFlow.StageEnum.VISUAL && confirmation.visual?.poll() == true
            }
            synchronized(this) {
                advanceConfirmation(confirmation, sample)
            }
        }
    }

    private fun containsConfirmation(pending: PendingConfirmation): Boolean =
        activeConfirmation === pending || suspendedConfirmations[pending.dispatch.actionId()] === pending

    private fun advanceConfirmation() {
        (listOfNotNull(activeConfirmation) + suspendedConfirmations.values.toList()).forEach { advanceConfirmation(it) }
    }

    private fun advanceConfirmation(pending: PendingConfirmation, sample: Result<Boolean> = Result.success(false)) {
        if (!containsConfirmation(pending)) return
        if (!GameObservationPublication.isCurrentAction(pending.dispatch, pending.suspendedForChoice)) {
            removeConfirmation(pending)
            return
        }
        val result = try {
            pending.state.advance(
                latestFrame, feedback.result().orElse(null), clock.instant(), checkVisual = sample::getOrThrow,
                startLog = { now, timeout -> feedback.sent(pending.dispatch.actionId(), now, timeout) },
                cancelLog = { reason -> feedback.cancel(pending.dispatch.actionId(), reason) },
            )
        } catch (_: CancellationException) {
            removeConfirmation(pending)
            return
        } catch (failure: Exception) {
            pending.state.unknown("动作确认失败：${failure.message ?: failure.javaClass.simpleName}")
        } ?: return
        if (result.status == ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE) {
            activeConfirmation = null
            suspendedConfirmations[pending.dispatch.actionId()] = pending
            pending.releaseInput()
            coordinator.observeResolution(result)
            return
        }
        removeConfirmation(pending)
        coordinator.observeResolution(result)
    }

    private fun removeConfirmation(pending: PendingConfirmation) {
        if (activeConfirmation === pending) activeConfirmation = null
        suspendedConfirmations.remove(pending.dispatch.actionId())
        feedback.result().orElse(null)?.takeIf {
            it.actionId == pending.dispatch.actionId() && it.status == ActionLogTracker.StatusEnum.WAITING
        }?.let { feedback.cancel("动作确认已结束，停止接受追踪") }
        try {
            pending.visual?.close()
        } catch (failure: Exception) {
            log.warn(failure, actionLogMarker) { "关闭动作视觉确认失败：actionId=${pending.dispatch.actionId()}" }
        } finally {
            pending.releaseInput()
        }
    }

    private fun clearConfirmation() {
        (listOfNotNull(activeConfirmation) + suspendedConfirmations.values.toList()).forEach(::removeConfirmation)
    }

    @Synchronized
    private fun inputFailed(dispatch: DispatchContext) {
        if (activeConfirmation?.dispatch === dispatch) {
            removeConfirmation(checkNotNull(activeConfirmation))
            feedback.cancel("输入执行未完成")
        }
    }

    @Synchronized
    fun pauseAsync(): CompletionStage<Void> {
        running = false
        publication.clearVisual()
        executor.invalidateSelection()
        choiceReadiness.reset()
        turnReadiness.reset()
        clearConfirmation()
        feedback.cancel("策略会话已暂停")
        feedback.clear()
        return drainInput(coordinator.pauseAsync())
    }

    @Synchronized
    fun inputUnavailable() {
        if (closed) return
        executor.invalidateSelection()
        choiceReadiness.reset()
        turnReadiness.reset()
        publication.clear()
        latestFrame?.let {
            platform.update(it.snapshot, null)
            coordinator.observe(Observation(it.snapshot, false), null)
        }
        latestLog = null
        clearConfirmation()
        identityMessage = "日志暂不可用"
        feedback.cancel("日志暂不可用")
        feedback.clear()
    }

    @Synchronized
    fun closeAsync(): CompletionStage<Void> {
        closeResult?.let { return it }
        closed = true
        running = false
        executor.invalidateSelection()
        choiceReadiness.reset()
        turnReadiness.reset()
        clearConfirmation()
        confirmationWorker.shutdown()
        choiceReadinessWorker.shutdown()
        platform.close()
        feedback.cancel("策略会话已关闭")
        feedback.clear()
        return drainInput(coordinator.closeAsync()).whenComplete { _, _ -> executor.close() }
            .also { closeResult = it }
    }

    /**
     * 等待输入调用实际退出，并保留会话清理的原始异常。
     */
    private fun drainInput(session: CompletionStage<Void>): CompletionStage<Void> =
        session.handle { _, failure -> failure }.thenCompose { failure ->
            executor.awaitIdle().handle<Void> { _, inputFailure ->
                if (failure != null) {
                    if (inputFailure != null && inputFailure !== failure) failure.addSuppressed(inputFailure)
                    throw CompletionException(failure)
                }
                if (inputFailure != null) throw CompletionException(inputFailure)
                null
            }
        }
}
