package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.sdk.*
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier

/**
 * 单个策略工厂的长期协调器；观测提交不调用插件，旧会话清理完成后才创建新会话。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GameStrategyCoordinator(
    private val factory: StrategyFactory,
    contextProvider: () -> PluginContext,
    private val clock: Clock,
    private val decisionBudget: Duration?,
    private val executor: ActionExecutor,
    private val interactionObserver: InteractionObserver,
    private val surrender: SurrenderPolicy? = null,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(GameStrategyCoordinator::class.java)
    private val actionLog = MarkerFactory.getMarker("ACTION")
    private val pluginLog = MarkerFactory.getMarker("PLUGIN")

    constructor(
        factory: StrategyFactory, initialConfig: PluginContext, clock: Clock, decisionBudget: Duration?,
        executor: ActionExecutor, interactionObserver: InteractionObserver, surrender: SurrenderPolicy? = null,
    ) : this(factory, FixedContext(initialConfig), clock, decisionBudget, executor, interactionObserver, surrender)

    constructor(
        factory: StrategyFactory, initialConfig: PluginContext, clock: Clock,
        decisionBudget: Duration?, executor: ActionExecutor
    ) :
            this(factory, initialConfig, clock, decisionBudget, executor, InteractionObserver.UNAVAILABLE)

    enum class PhaseEnum {
        WAITING_FOR_STATE, STARTING, DECIDING, DISPATCHING, AWAITING_RESOLUTION,
        WAITING_FOR_CHANGE, PAUSED, STOPPING, FAILED, CLOSED
    }

    /** 执行器尚未返回时 result 为空。 */
    data class PendingAction(
        val actionId: String,
        val action: GameAction,
        val sourceStateVersion: StateVersion,
        val result: ActionResult?
    ) {
        fun actionId() = actionId
        fun action() = action
        fun sourceStateVersion() = sourceStateVersion
        fun result() = result
    }

    data class Status(
        val phase: PhaseEnum, val observationVersion: StateVersion?, val playerId: Int?, val requestKind: RequestKindEnum?,
        val detail: String, val pendingAction: PendingAction?, val failure: Throwable?
    ) {
        fun failureMessage(): String = failure?.let { it.message ?: it.javaClass.simpleName }.orEmpty()
        fun phase() = phase
        fun observationVersion() = observationVersion
        fun playerId() = playerId
        fun requestKind() = requestKind
        fun detail() = detail
        fun pendingAction() = pendingAction
        fun failure() = failure
    }

    private val control = Executors.newSingleThreadScheduledExecutor { daemon(it, "strategy-coordinator") }
    private var surrenderCheck: ScheduledFuture<*>? = null
    private var rejectedSurrender: StateVersion? = null
    private val lifecycle = Executors.newSingleThreadExecutor { daemon(it, "strategy-factory") }
    private val desired =
        AtomicReference(
            Desired(
                null,
                null,
                true,
                contextProvider,
                0,
                0,
                false,
                SessionEnd.ReasonEnum.STATE_UNAVAILABLE
            )
        )
    private val drainQueued = AtomicBoolean()
    private val outstanding = AtomicReference<Dispatch?>()
    private val suspendedActions = mutableMapOf<String, Dispatch>()
    private val lastActionRecord = AtomicReference<PendingAction?>()
    private val closeResult = CompletableFuture<Void>()
    private val actionPrefix = actionTimeFormat.format(clock.instant().atZone(clock.zone))
    private val attemptedEvents = mutableMapOf<Scope, Stamp>()
    private val pauseWaiters = mutableListOf<CompletableFuture<Void>>()

    @Volatile
    private var published = Status(PhaseEnum.WAITING_FOR_STATE, null, null, null, "尚未收到游戏观测", null, null)

    // 以下状态仅在 control 线程中修改。
    private var current: Run? = null
    private var creating = false
    private var stopping: Run? = null
    private var computing: Attempt? = null
    private var failure: Throwable? = null
    private var lastOutcome = "等待新的游戏观测"
    private var actionResultEvent = 0L
    private var requestKind: RequestKindEnum? = null

    init {
        require(decisionBudget == null || !decisionBudget.isNegative && !decisionBudget.isZero) { "决策时限必须为正数" }
    }

    /** 未知身份以 null 表示；同局内倒退的观测版本直接报错。 */
    fun observe(observation: Observation, localPlayerId: Int?) {
        require(localPlayerId == null || localPlayerId > 0) { "玩家ID必须为正数或为空" }
        desired.updateAndGet { previous ->
            requireOpen(previous)
            val before = previous.observation
            require(
                before == null || !sameGame(
                    before,
                    observation
                ) || observation.snapshot.version.revision >= before.snapshot.version.revision
            ) {
                "同局观测版本倒退：${before!!.snapshot.version} -> ${observation.snapshot.version}"
            }
            val boundary = before != null && (!sameGame(before, observation) || previous.playerId != localPlayerId ||
                    before.snapshot.syncStatus != observation.snapshot.syncStatus && observation.snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED)
            previous.copy(
                observation = observation,
                playerId = localPlayerId,
                lifecycleVersion = previous.lifecycleVersion + if (boundary) 1 else 0,
                closing = false,
                boundaryReason = if (boundary) observationBoundary(
                    previous,
                    observation,
                    localPlayerId
                ) else previous.boundaryReason
            )
        }
        signal()
    }

    /** 异步等待旧会话与创建任务清理完毕。 */
    fun pauseAsync(): CompletionStage<Void> {
        val result = CompletableFuture<Void>()
        desired.updateAndGet { previous ->
            requireOpen(previous)
            previous.copy(
                enabled = false,
                lifecycleVersion = previous.lifecycleVersion + 1,
                closing = false,
                boundaryReason = SessionEnd.ReasonEnum.PAUSED
            )
        }
        if (!post { pauseWaiters.add(result); reconcile() }) closeResult.whenComplete { _, error ->
            if (error == null) result.complete(null) else result.completeExceptionally(error)
        }
        return result.minimalCompletionStage()
    }

    fun resume() {
        desired.updateAndGet { previous -> requireOpen(previous); previous.copy(enabled = true, closing = false) }
        signal()
    }

    /**
     * 宿主收到手动动作后，在当前观测上唤醒一次决策。
     */
    fun requestDecision() {
        post {
            actionResultEvent++
            reconcile()
        }
    }

    fun updateConfig(config: PluginContext) {
        val fixed = FixedContext(config)
        desired.updateAndGet { previous ->
            requireOpen(previous)
            if (previous.contextProvider == fixed) previous else previous.copy(
                contextProvider = fixed,
                configVersion = previous.configVersion + 1,
                lifecycleVersion = previous.lifecycleVersion + 1,
                closing = false,
                boundaryReason = SessionEnd.ReasonEnum.CONFIGURATION_CHANGED
            )
        }
        signal()
    }

    fun status(): Status = published.copy(pendingAction = outstanding.get()?.action)

    /** 最近一次动作的原始结果，仅用于诊断，不阻塞后续会话。 */
    fun lastAction(): PendingAction? = lastActionRecord.get()

    /** 宿主或插件发生执行异常时保留原异常并结束当前会话；动作结果通过 observeResolution 报告。 */
    fun reportFailure(error: Throwable): CompletionStage<Void> {
        val result = CompletableFuture<Void>()
        if (!post {
                if (desired.get().closing) result.completeExceptionally(error)
                else {
                    fail(error)
                    reconcile()
                    result.complete(null)
                }
            }) result.completeExceptionally(error)
        return result.minimalCompletionStage()
    }

    fun observeResolution(actionId: String, status: ActionResult.StatusEnum): CompletionStage<Boolean> =
        observeResolution(ActionResult(actionId, status, "宿主观测到动作结果"))

    /** 动作失败结束本次动作，保留详细结果并以反馈事件驱动当前观测上的新决策。 */
    fun observeResolution(outcome: ActionResult): CompletionStage<Boolean> {
        require(terminal(outcome.status)) { "动作终态不能是 SENT" }
        val result = CompletableFuture<Boolean>()
        if (!post { applyResolution(outcome, result) }) result.complete(false)
        return result.minimalCompletionStage()
    }

    private fun applyResolution(outcome: ActionResult, result: CompletableFuture<Boolean>) {
        val dispatch = outstanding.get()?.takeIf { it.action.actionId == outcome.actionId }
            ?: suspendedActions[outcome.actionId]
        if (dispatch == null || dispatch.owner != current?.runner) {
            result.complete(false)
            return
        }
        if (dispatch.action.result == null) {
            dispatch.afterSubmission.add { applyResolution(outcome, result) }
            return
        }
        if (!dispatch.owner.observeResolution(outcome)) {
            result.complete(false)
            return
        }
        if (outstanding.get() === dispatch) outstanding.set(null)
        if (outcome.status == ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE)
            suspendedActions[outcome.actionId] = dispatch
        else suspendedActions.remove(outcome.actionId)
        lastActionRecord.set(dispatch.action.copy(result = outcome))
        recordOutcome(outcome, dispatch.action)
        result.complete(true)
        reconcile()
    }

    fun closeAsync(): CompletionStage<Void> {
        val before = desired.getAndUpdate {
            it.copy(
                enabled = false, lifecycleVersion = it.lifecycleVersion + 1,
                closing = true, boundaryReason = SessionEnd.ReasonEnum.HOST_CLOSED
            )
        }
        if (!before.closing) signal()
        return closeResult.minimalCompletionStage()
    }

    override fun close() {
        closeAsync()
    }

    private fun signal() {
        if (drainQueued.compareAndSet(false, true) && !post { drainQueued.set(false); reconcile() }) drainQueued.set(
            false
        )
    }

    private fun post(task: () -> Unit): Boolean = try {
        control.execute {
            try {
                task()
            } catch (error: Throwable) {
                fail(error)
                publish(PhaseEnum.FAILED, error.message ?: error.javaClass.name)
                completePauseWaiters()
            }
        }
        true
    } catch (closed: RejectedExecutionException) {
        if (!desired.get().closing) throw closed
        false
    }

    private fun reconcile() {
        val wanted = desired.get()
        current?.runner?.observationChanged()
        val target = spec(wanted)
        if (target == null) {
            stopSurrenderCheck()
            rejectedSurrender = null
        }
        current?.let { run ->
            if (run.spec != target && !awaitingConcede(run.spec, wanted)) stopCurrent(wanted.boundaryReason)
        }
        if (creating || stopping != null) {
            publish(
                if (failure != null) PhaseEnum.FAILED else if (wanted.closing || !wanted.enabled || target == null || stopping != null) PhaseEnum.STOPPING else PhaseEnum.STARTING,
                failure?.let { it.message ?: it.javaClass.name } ?: "等待策略会话清理完成")
            return
        }
        completePauseWaiters()
        if (wanted.closing) {
            publish(PhaseEnum.CLOSED, "策略会话已关闭")
            lifecycle.shutdown(); control.shutdown()
            closeResult.complete(null)
            return
        }
        if (failure != null) {
            publish(PhaseEnum.FAILED, failure!!.message ?: failure!!.javaClass.name); return
        }
        if (!wanted.enabled) {
            publish(PhaseEnum.PAUSED, "策略已暂停"); return
        }
        if (outstanding.get() != null) {
            cancelComputation(); publish(PhaseEnum.AWAITING_RESOLUTION, "等待当前动作的日志结果"); return
        }
        val request = DecisionRequest.infer(wanted.observation, wanted.playerId)
        requestKind = request?.kind
        if (target != null && checkSurrender(wanted, target, request)) return
        val activeAttempt = computing
        if (activeAttempt != null && wanted.observation != null &&
            DecisionBoundary.reason(
                activeAttempt.observation.snapshot, wanted.observation.snapshot,
                checkNotNull(wanted.playerId)
            ) != null
        ) cancelComputation()
        if (computing != null) {
            publish(PhaseEnum.DECIDING, "正在计算策略动作"); return
        }
        if (target == null || request == null) {
            cancelComputation(); publish(PhaseEnum.WAITING_FOR_STATE, "游戏状态或本方身份尚未完整"); return
        }
        val stamp = stamp(wanted)
        current?.blockedActions?.values?.removeIf { !it.stillApplies(wanted.observation!!.snapshot) }
        if (alreadyAttempted(stamp)) {
            publish(PhaseEnum.WAITING_FOR_CHANGE, lastOutcome); return
        }
        val running = current
        if (running == null) create(target, wanted.contextProvider, stamp) else decide(
            running,
            wanted.observation!!,
            request,
            stamp
        )
    }

    private fun stopSurrenderCheck() {
        surrenderCheck?.cancel(false)
        surrenderCheck = null
    }

    private fun checkSurrender(wanted: Desired, target: Spec, request: DecisionRequest?): Boolean {
        val policy = surrender ?: return false
        val observation = checkNotNull(wanted.observation)
        val state = observation.snapshot
        if (!policy.supports(state)) {
            stopSurrenderCheck()
            return false
        }
        if (policy.observe(state.version)) {
            stopSurrenderCheck()
            publish(PhaseEnum.WAITING_FOR_CHANGE, "已请求投降，等待对局结束")
            return true
        }
        // 双方都没有新动作时，仍需检查超时和刚保存的设置。
        if (surrenderCheck == null) {
            surrenderCheck = control.scheduleWithFixedDelay(::signal, 1, 1, TimeUnit.SECONDS)
        }
        if (!observation.decisionReady || !observation.scopeActive || state.player(target.playerId).entity == null)
            return false
        val trigger = policy.evaluate(state, target.playerId, request?.kind) ?: return false
        cancelComputation()
        if (rejectedSurrender == state.version) {
            publish(PhaseEnum.WAITING_FOR_CHANGE, lastOutcome)
            return true
        }
        val run = current
        if (run == null) {
            val stamp = stamp(wanted)
            if (alreadyAttempted(stamp)) publish(PhaseEnum.WAITING_FOR_CHANGE, lastOutcome)
            else create(target, wanted.contextProvider, stamp)
            return true
        }
        if (desired.get() !== wanted) return true
        stopSurrenderCheck()
        val id = "$actionPrefix-${nextAction.incrementAndGet()}"
        log.info(
            actionLog,
            "触发自动投降：${trigger.reason.title}，实际值=${trigger.actual}，阈值=${trigger.limit}，actionId=$id"
        )
        val ticket = run.runner.surrender(observation, target.playerId, id, request, policy)
        dispatch(run, ticket)
        return true
    }

    private fun create(target: Spec, contextProvider: () -> PluginContext, stamp: Stamp) {
        creating = true
        publish(PhaseEnum.STARTING, "正在创建策略会话")
        lifecycle.execute {
            val creation = runCatching {
                val config = contextProvider()
                val session = java.util.Objects.requireNonNull(factory.createSession(config), "策略工厂未返回会话")
                session to config
            }
            post {
                creating = false
                val failed = creation.exceptionOrNull()
                if (failed != null) {
                    markAttempted(stamp)
                    lastOutcome = "策略会话创建失败：${failed.message ?: failed.javaClass.simpleName}"
                    log.error(pluginLog, lastOutcome, failed)
                } else {
                    val (created, config) = creation.getOrThrow()
                    val runner = StrategyRunner(
                        created,
                        config,
                        clock,
                        Supplier { observationFor(target) },
                        interactionObserver
                    )
                    current = Run(target, runner)
                    runner.callbackFailure().whenComplete { _, callbackError ->
                        if (callbackError != null) post {
                            callbackFailed(
                                runner,
                                callbackError
                            )
                        }
                    }
                }
                reconcile()
            }
        }
    }

    private fun observationFor(owner: Spec): Observation {
        val latest = desired.get()
        val observation = checkNotNull(latest.observation) { "游戏观测不可用" }
        return when {
            owner == spec(latest) -> observation
            awaitingConcede(owner, latest) -> observation.copy(decisionReady = false)
            else -> observation.copy(decisionReady = false, scopeActive = false)
        }
    }

    private fun awaitingConcede(owner: Spec, latest: Desired): Boolean {
        val action = outstanding.get()?.action ?: return false
        val snapshot = latest.observation?.snapshot ?: return false
        return action.action is GameAction.Concede &&
                (action.result == null || action.result.status == ActionResult.StatusEnum.SENT) &&
                latest.enabled && !latest.closing && latest.boundaryReason == SessionEnd.ReasonEnum.GAME_ENDED &&
                latest.lifecycleVersion == owner.lifecycleVersion + 1 && latest.configVersion == owner.configVersion &&
                latest.playerId == owner.playerId && snapshot.syncStatus == SyncStatusEnum.ENDED &&
                GameKey.of(snapshot.version) == owner.key && GameKey.of(action.sourceStateVersion) == owner.key
    }

    private fun decide(run: Run, observation: Observation, request: DecisionRequest, stamp: Stamp) {
        val attempt = Attempt(stamp, request, "$actionPrefix-${nextAction.incrementAndGet()}", observation)
        if (request.kind == RequestKindEnum.MULLIGAN) {
            log.info(
                actionLog, "调度换牌决策：actionId=${attempt.actionId}，version=${observation.snapshot.version}，" +
                        "actionResultEvent=${stamp.actionResultEvent}，visualRevision=${stamp.visualRevision}"
            )
        }
        computing = attempt
        publish(PhaseEnum.DECIDING, "正在计算策略动作")
        run.runner.decide(
            observation,
            request.kind,
            run.spec.playerId,
            attempt.actionId,
            request.choiceId,
            decisionBudget?.let { clock.instant().plus(it) } ?: Instant.MAX
        )
            .whenComplete { ticket, error -> post { decided(run, attempt, ticket, error) } }
    }

    private fun decided(run: Run, attempt: Attempt, ticket: DecisionTicket?, error: Throwable?) {
        if (current !== run || computing !== attempt) return
        val latest = desired.get()
        if (run.spec != spec(latest) || latest.observation == null ||
            DecisionBoundary.reason(
                attempt.observation.snapshot,
                latest.observation.snapshot,
                run.spec.playerId
            ) != null
        ) {
            cancelComputation(); reconcile(); return
        }
        computing = null
        markAttempted(attempt.stamp)
        if (error != null) {
            val cause = unwrap(error)
            lastOutcome = "跳过本次策略决策：${cause.message ?: cause.javaClass.simpleName}"
            log.error(pluginLog, lastOutcome, cause)
            if (cause !is Exception || cause is TimeoutException) stopCurrent(SessionEnd.ReasonEnum.DECISION_FAILED)
            reconcile(); return
        }
        if (surrender != null && checkSurrender(
                latest,
                run.spec,
                DecisionRequest.infer(latest.observation, latest.playerId)
            )
        ) return
        val decision = checkNotNull(ticket).decision
        if (decision is Decision.Wait) {
            lastOutcome = decision.reason; reconcile(); return
        }
        markAttempted(
            attempt.stamp.copy(
                revision = ticket.sourceContext.snapshot.version.revision,
                visualRevision = ticket.sourceContext.observation.visualRevision
            )
        )
        // 保留首次拒绝反馈，允许策略改选其他动作。无关画面变化不能解除战场布局限制。
        if ((decision as Decision.Action).action in run.blockedActions) {
            lastOutcome = "等待战场布局变化"
            reconcile()
            return
        }
        dispatch(run, ticket)
    }

    private fun dispatch(run: Run, ticket: DecisionTicket) {
        val action = (ticket.decision as Decision.Action).action
        val pending = PendingAction(ticket.context.decisionId, action, ticket.sourceContext.snapshot.version, null)
        outstanding.set(Dispatch(pending, run.runner))
        lastActionRecord.set(pending)
        publish(PhaseEnum.DISPATCHING, "正在执行策略动作")
        run.runner.execute(ticket, executor).whenComplete { result, failed ->
            post {
                val previous = outstanding.get()
                val record = pending.copy(result = result)
                if (previous?.action?.actionId == pending.actionId && current === run) {
                    lastActionRecord.set(record)
                    if (failed != null) {
                        outstanding.set(null)
                        fail(unwrap(failed))
                    } else {
                        val outcome = checkNotNull(result)
                        if (ticket.surrender != null && outcome.status == ActionResult.StatusEnum.REJECTED) {
                            rejectedSurrender = pending.sourceStateVersion
                        }
                        if (outcome.status == ActionResult.StatusEnum.REJECTED) {
                            outcome.boardRejection?.let { run.blockedActions[pending.action] = it }
                        }
                        recordOutcome(outcome, pending)
                        if (outcome.status == ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE)
                            suspendedActions[outcome.actionId] = Dispatch(record, run.runner)
                        if (outcome.status == ActionResult.StatusEnum.SENT) outstanding.set(Dispatch(record, run.runner))
                        else outstanding.set(null)
                    }
                    previous.afterSubmission.forEach { it() }
                }
                reconcile()
            }
        }
    }

    private fun recordOutcome(outcome: ActionResult, pending: PendingAction) {
        if (pending.action is GameAction.Concede && outcome.status != ActionResult.StatusEnum.REJECTED) {
            surrender?.claim(pending.sourceStateVersion)
        }
        lastOutcome = outcome.detail
        val message = buildString {
            append("策略动作结果：actionId=${outcome.actionId}，action=${pending.action}，")
            append("status=${outcome.status}，detail=${outcome.detail}")
            if (outcome.evidence.log || outcome.evidence.visual) {
                append("，日志确认=${outcome.evidence.log}，视觉确认=${outcome.evidence.visual}")
            }
        }
        when (outcome.status) {
            ActionResult.StatusEnum.SENT, ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE ->
                log.debug(actionLog, message)
            ActionResult.StatusEnum.EXECUTED, ActionResult.StatusEnum.CONFIRMED ->
                log.info(actionLog, message)
            ActionResult.StatusEnum.REJECTED, ActionResult.StatusEnum.TIMED_OUT, ActionResult.StatusEnum.UNKNOWN ->
                log.warn(actionLog, message)
        }
        if (outcome.status !in setOf(
                ActionResult.StatusEnum.SENT,
                ActionResult.StatusEnum.EXECUTED,
                ActionResult.StatusEnum.CONFIRMED
            )
        ) {
            // 动作反馈本身就是新事件，不要求失败的鼠标操作产生游戏状态变化。
            val latest = desired.get()
            if (latest.observation?.snapshot?.version?.let { GameKey.of(it) == GameKey.of(pending.sourceStateVersion) } == true)
                actionResultEvent++
        }
    }

    private fun cancelComputation() {
        if (computing == null) return
        computing = null; current?.runner?.cancel()
    }

    private fun callbackFailed(runner: StrategyRunner, error: Throwable) {
        if (current?.runner != runner) return
        val latest = desired.get()
        if (latest.observation != null) markAttempted(stamp(latest))
        lastOutcome = "策略回调失败：${unwrap(error).message}"
        log.error(pluginLog, lastOutcome, unwrap(error))
        stopCurrent(SessionEnd.ReasonEnum.CALLBACK_FAILED); reconcile()
    }

    private fun stopCurrent(reason: SessionEnd.ReasonEnum) {
        cancelComputation()
        val previous = checkNotNull(current)
        current = null; stopping = previous
        outstanding.getAndSet(null)?.let {
            lastActionRecord.set(it.action)
            it.afterSubmission.forEach { resolution -> resolution() }
        }
        suspendedActions.clear()
        val finalSnapshot = desired.get().observation?.snapshot
        val ending = if (reason != SessionEnd.ReasonEnum.GAME_ENDED) reason else when {
            finalSnapshot == null || finalSnapshot.syncStatus != SyncStatusEnum.ENDED -> SessionEnd.ReasonEnum.STATE_UNAVAILABLE
            previous.spec.key == GameKey.of(finalSnapshot.version) -> reason
            previous.spec.key.sessionId == finalSnapshot.version.sessionId -> SessionEnd.ReasonEnum.STATE_REBUILT
            else -> SessionEnd.ReasonEnum.OBSERVATION_REPLACED
        }
        previous.runner.closeAsync(SessionEnd(ending, finalSnapshot)).whenComplete { _, error ->
            post {
                stopping = null
                if (error != null) {
                    log.error(pluginLog, "策略会话清理失败", unwrap(error))
                }
                reconcile()
            }
        }
    }

    private fun fail(error: Throwable) {
        stopSurrenderCheck()
        if (failure == null) failure = error else if (failure !== error) failure!!.addSuppressed(error)
        if (current != null) stopCurrent(SessionEnd.ReasonEnum.DECISION_FAILED)
    }

    private fun completePauseWaiters() {
        if (current != null || creating || stopping != null) return
        val waiting = pauseWaiters.toList(); pauseWaiters.clear()
        waiting.forEach { it.complete(null) }
    }

    private fun publish(phase: PhaseEnum, detail: String) {
        val latest = desired.get()
        val observation = latest.observation
        if (published.phase != phase && observation?.snapshot?.step?.contains("MULLIGAN") == true &&
            phase in setOf(PhaseEnum.WAITING_FOR_STATE, PhaseEnum.WAITING_FOR_CHANGE, PhaseEnum.AWAITING_RESOLUTION)
        ) {
            log.info(
                actionLog, "换牌调度等待：phase=$phase，version=${observation.snapshot.version}，" +
                        "decisionReady=${observation.decisionReady}，requestKind=$requestKind，" +
                        "actionResultEvent=$actionResultEvent，visualRevision=${observation.visualRevision}，detail=$detail"
            )
        }
        // 状态发布只呈现已完成的推断，失败上报不能再次解析导致失败的输入。
        published = Status(
            phase, latest.observation?.snapshot?.version, latest.playerId,
            if (failure == null) requestKind else null, detail, null, failure
        )
    }

    private fun alreadyAttempted(stamp: Stamp): Boolean {
        val previous = attemptedEvents[stamp.scope] ?: return false
        return previous.revision >= stamp.revision && previous.actionResultEvent >= stamp.actionResultEvent &&
                previous.visualRevision >= stamp.visualRevision
    }

    private fun markAttempted(stamp: Stamp) {
        attemptedEvents[stamp.scope] = stamp
    }

    private fun stamp(desired: Desired): Stamp {
        val version = desired.observation!!.snapshot.version
        return Stamp(
            Scope(GameKey.of(version), desired.playerId, desired.configVersion), version.revision, actionResultEvent,
            desired.observation.visualRevision
        )
    }

    private data class FixedContext(val context: PluginContext) : () -> PluginContext {
        override fun invoke() = context
    }

    private data class Desired(
        val observation: Observation?, val playerId: Int?, val enabled: Boolean, val contextProvider: () -> PluginContext,
        val configVersion: Long, val lifecycleVersion: Long, val closing: Boolean,
        val boundaryReason: SessionEnd.ReasonEnum
    )

    private data class GameKey(val sessionId: String, val epoch: Long) {
        companion object {
            fun of(version: StateVersion) = GameKey(version.sessionId, version.epoch)
        }
    }

    private data class Spec(val key: GameKey, val playerId: Int, val configVersion: Long, val lifecycleVersion: Long)
    private data class Scope(val key: GameKey, val playerId: Int?, val configVersion: Long)
    private data class Stamp(
        val scope: Scope,
        val revision: Long,
        val actionResultEvent: Long,
        val visualRevision: Long
    )

    private class Run(val spec: Spec, val runner: StrategyRunner) {
        val blockedActions = mutableMapOf<GameAction, ActionSlots.BoardRejection>()
    }
    private data class Attempt(
        val stamp: Stamp,
        val request: DecisionRequest,
        val actionId: String,
        val observation: Observation
    )

    private class Dispatch(val action: PendingAction, val owner: StrategyRunner) {
        val afterSubmission = mutableListOf<() -> Unit>()
    }

    companion object {
        private val actionTimeFormat = DateTimeFormatter.ofPattern("mmss")
        private val nextAction = AtomicLong()

        private fun spec(desired: Desired): Spec? {
            val observation = desired.observation ?: return null
            val playerId = desired.playerId ?: return null
            if (desired.closing || !desired.enabled || observation.snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED) return null
            return Spec(
                GameKey.of(observation.snapshot.version),
                playerId,
                desired.configVersion,
                desired.lifecycleVersion
            )
        }

        private fun sameGame(first: Observation, second: Observation) =
            GameKey.of(first.snapshot.version) == GameKey.of(second.snapshot.version)

        private fun observationBoundary(previous: Desired, next: Observation, playerId: Int?): SessionEnd.ReasonEnum {
            val before = previous.observation!!.snapshot.version
            val after = next.snapshot.version
            return when {
                before.sessionId != after.sessionId -> SessionEnd.ReasonEnum.OBSERVATION_REPLACED
                before.epoch != after.epoch -> SessionEnd.ReasonEnum.STATE_REBUILT
                previous.playerId != playerId -> SessionEnd.ReasonEnum.IDENTITY_CHANGED
                next.snapshot.syncStatus == SyncStatusEnum.ENDED -> SessionEnd.ReasonEnum.GAME_ENDED
                else -> SessionEnd.ReasonEnum.STATE_UNAVAILABLE
            }
        }

        private fun requireOpen(desired: Desired) {
            check(!desired.closing) { "策略协调器已关闭" }
        }

        private fun terminal(status: ActionResult.StatusEnum) = status != ActionResult.StatusEnum.SENT
        private fun unwrap(error: Throwable): Throwable {
            var result = error
            while ((result is CompletionException || result is ExecutionException) && result.cause != null) result =
                result.cause!!
            return result
        }

        private fun daemon(task: Runnable, name: String) = Thread(task, name).apply { isDaemon = true }
    }
}
