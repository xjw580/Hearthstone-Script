/**
 * @author 肖嘉威
 * @date 2026/10/24
 */
package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.sdk.*
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.lang.AutoCloseable
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier
import java.util.function.Supplier
import kotlin.math.max

/**
 * 串行执行单个策略会话。取消会中断工作线程，但无法强制终止不合作的插件。
 * 未退出的回调会延迟后续回调与 closeAsync()，独立截止时间仍会完成对应请求。
 */
class StrategyRunner(
    private val session: StrategySession,
    private var config: PluginContext,
    private val clock: Clock,
    private val observation: Supplier<Observation?>,
    private val interactionObserver: InteractionObserver,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(StrategyRunner::class.java)
    private val actionLog = MarkerFactory.getMarker("ACTION")
    private val pluginLog = MarkerFactory.getMarker("PLUGIN")

    constructor(session: StrategySession, config: PluginContext, clock: Clock, observation: Supplier<Observation?>) :
            this(session, config, clock, observation, InteractionObserver.UNAVAILABLE)

    private val lock = Any()
    private val observationChanges = Object()
    private val worker: ThreadPoolExecutor
    private val deadlines: ScheduledExecutorService
    private val decisionIds: MutableSet<String> = HashSet<String>()
    private val closedResult = CompletableFuture<Void>()
    private val callbackFailureResult = CompletableFuture<Void>()
    private var generation: Long = 0
    private var closed = false
    private var pending: PendingDecision? = null
    private var inFlight: PendingAction? = null
    private val suspendedActions = mutableMapOf<String, PendingAction>()
    private var callbackFailure: Throwable? = null
    private var started = false // 仅由工作线程访问

    init {
        worker = ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            LinkedBlockingQueue<Runnable?>(),
            ThreadFactory { runnable: Runnable? -> Companion.daemon(runnable!!, "strategy-session") })
        deadlines = Executors.newSingleThreadScheduledExecutor(ThreadFactory { runnable: Runnable? ->
            Companion.daemon(
                runnable!!,
                "strategy-deadlines"
            )
        })
    }

    /** 决策标识在当前运行器内必须唯一，已拒绝或已完成的动作也不能复用标识。 */
    fun decide(
        kind: RequestKindEnum, playerId: Int, decisionId: String,
        choiceId: Int?, deadline: Instant
    ): CompletionStage<DecisionTicket> {
        val current: Observation
        try {
            current = observation.get() ?: throw NullPointerException("Observation is unavailable")
        } catch (error: Throwable) {
            return CompletableFuture.failedFuture<DecisionTicket>(error)
        }
        return decide(current, kind, playerId, decisionId, choiceId, deadline)
    }

    /** 固定本次请求观测，发送前仍通过实时状态供应器重新校验。 */
    fun decide(
        current: Observation, kind: RequestKindEnum, playerId: Int,
        decisionId: String, choiceId: Int?, deadline: Instant
    ): CompletionStage<DecisionTicket> {
        Objects.requireNonNull<Observation?>(current, "current")
        val previous: PendingDecision?
        val request: PendingDecision
        synchronized(lock) {
            if (closed) return CompletableFuture.failedFuture<DecisionTicket>(IllegalStateException("Strategy is closed"))
            if (callbackFailure != null) return CompletableFuture.failedFuture<DecisionTicket>(callbackFailure)
            if (inFlight != null) return CompletableFuture.failedFuture<DecisionTicket>(IllegalStateException("An action is awaiting explicit resolution"))
            if (!current.decisionReady || current.snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED) return CompletableFuture.failedFuture<DecisionTicket>(
                IllegalStateException("Observation is not ready")
            )
            if (!clock.instant().isBefore(deadline)) return CompletableFuture.failedFuture<DecisionTicket>(
                TimeoutException("Decision deadline passed")
            )
            if (decisionIds.contains(decisionId)) return CompletableFuture.failedFuture<DecisionTicket>(
                IllegalArgumentException("Decision id was already used")
            )
            val signal = AtomicBoolean()
            val cancellation = Cancellation { signal.get() }
            val observations = LiveDecisionObservations(
                current, playerId, cancellation, deadline, clock,
                observation, interactionObserver, observationChanges
            )
            val context = DecisionContext(
                kind, current.snapshot, playerId, decisionId,
                choiceId, deadline, cancellation, config, current.forPlayer(playerId), observations
            )
            previous = invalidateLocked()
            request = PendingDecision(generation, context, signal, config)
            pending = request
            decisionIds.add(decisionId)
            if (deadline != Instant.MAX) {
                request.timeout =
                    deadlines.schedule(Runnable { expire(request) }, delayNanos(deadline), TimeUnit.NANOSECONDS)
            }
            request.task = worker.submit(Runnable { compute(request) })
        }
        stop(previous, CancellationException("Decision superseded"))
        return request.result.minimalCompletionStage()
    }

    private fun compute(request: PendingDecision) {
        var ticket: DecisionTicket? = null
        var failure: Throwable? = null
        try {
            if (request.signal.get()) throw CancellationException("Decision invalidated")
            synchronized(lock) {
                callbackFailure?.let { throw it }
            }
            if (!started) {
                started = true
                try {
                    session.onSessionStart(SessionStart(request.context.snapshot.version, request.context.playerId))
                } catch (error: Throwable) {
                    failCallback(error)
                    throw error
                }
            }
            if (request.signal.get()) throw CancellationException("Decision invalidated")
            val decision = Objects.requireNonNull<Decision>(session.decide(request.context), "Strategy returned null")
            val source = (decision as? Decision.Action)?.basedOn
            val initial = request.context
            val sourceContext = if (source == null) initial else DecisionContext(
                initial.requestKind, source.snapshot, initial.playerId, initial.decisionId,
                initial.choiceId, initial.deadline, initial.cancellation, request.config, source
            )
            ticket = DecisionTicket(this, request.generation, request.context, decision, sourceContext)
        } catch (error: Throwable) {
            failure = error
        }
        synchronized(lock) {
            if (request.settled) return
            request.settled = true
            if (request.signal.get()) failure = CancellationException("Decision invalidated")
            else if (request.context.isExpired(clock.instant())) failure = TimeoutException("Decision deadline passed")
        }
        request.timeout?.cancel(false)
        if (failure != null) request.result.completeExceptionally(failure)
        else request.result.complete(ticket)
    }

    private fun expire(request: PendingDecision) {
        synchronized(lock) {
            if (pending != request || request.settled) return
            request.signal.set(true)
            generation++
            request.settled = true
        }
        interrupt(request)
        request.result.completeExceptionally(TimeoutException("Decision deadline passed"))
    }

    /** 撤销计算与排队发送许可，同时保留可能已经发送但尚未确认的动作。 */
    fun cancel() {
        val previous: PendingDecision?
        synchronized(lock) { previous = invalidateLocked() }
        stop(previous, CancellationException("Decision invalidated"))
    }

    fun observationChanged() {
        synchronized(observationChanges) { observationChanges.notifyAll() }
    }

    fun updateConfig(next: PluginContext) {
        Objects.requireNonNull<PluginContext?>(next)
        val previous: PendingDecision?
        synchronized(lock) {
            check(!closed) { "Strategy is closed" }
            config = next
            previous = invalidateLocked()
        }
        stop(previous, CancellationException("Configuration changed"))
    }

    private fun invalidateLocked(): PendingDecision? {
        generation++
        val previous = pending
        previous?.signal?.set(true)
        pending = null
        return previous
    }

    private fun stop(request: PendingDecision?, reason: Throwable) {
        if (request == null) return
        val publish: Boolean
        synchronized(lock) {
            publish = !request.settled
            request.settled = true
        }
        interrupt(request)
        if (publish) request.result.completeExceptionally(reason)
    }

    private fun interrupt(request: PendingDecision) {
        // 先确定完成结果再中断，避免插件抛出的中断异常覆盖原始超时或取消原因。
        request.timeout?.cancel(false)
        request.task!!.cancel(true)
        worker.purge()
    }

    /**
     * 宿主投降独立于插件请求，共用动作的取消、执行时限及确认流程。
     */
    internal fun surrender(
        current: Observation, playerId: Int, id: String, request: DecisionRequest?, policy: SurrenderPolicy
    ): DecisionTicket = synchronized(lock) {
        val context = DecisionContext(
            request?.kind ?: RequestKindEnum.TURN, current.snapshot, playerId, id, request?.choiceId, Instant.MAX,
            Cancellation { synchronized(lock) { closed } }, config, current.forPlayer(playerId)
        )
        DecisionTicket(this, generation, context, Decision.Action(GameAction.Concede()), surrender = policy)
    }

    /** 执行器必须及时返回，实际输入前再次校验当前上下文。 */
    fun execute(ticket: DecisionTicket, executor: ActionExecutor): CompletionStage<ActionResult> {
        Objects.requireNonNull<DecisionTicket>(ticket)
        Objects.requireNonNull<ActionExecutor?>(executor)
        val id = ticket.context().decisionId
        val action = synchronized(lock) {
            if (ticket.owner != this || !ticket.consumed.compareAndSet(false, true)) return rejected(
                id,
                "Foreign or already consumed decision"
            )
            if (closed || callbackFailure != null || ticket.generation != generation || ticket.context()
                    .cancellation.isCancelled()
            ) return rejectTicketLocked(ticket, "Decision was cancelled")
            if (ticket.context().isExpired(clock.instant())) return rejectTicketLocked(ticket, "Decision expired")
            if (inFlight != null) return rejectTicketLocked(ticket, "An action is awaiting explicit resolution")
            ticket.decision() as? Decision.Action ?: return rejected(id, "Strategy requested waiting")
        }
        val executionDeadline: Instant
        val timeoutNanos: Long?
        try {
            val timeout = executor.executionTimeout(ticket.sourceContext, action)
            executionDeadline = timeout?.let {
                require(!it.isNegative && !it.isZero) { "动作执行时限必须为正数" }
                clock.instant().plus(it)
            } ?: Instant.MAX
            timeoutNanos = timeout?.let { delayNanos(executionDeadline) }
        } catch (failure: Exception) {
            val result = ActionResult(id, ActionResult.StatusEnum.REJECTED, "跳过当前动作：${failure.message ?: failure.javaClass.simpleName}")
            val observed = observedVersion()
            synchronized(lock) {
                if (!closed && callbackFailure == null) feedbackLocked(ticket, result, observed)
            }
            return CompletableFuture.completedFuture(result)
        } catch (failure: Throwable) {
            return CompletableFuture.failedFuture(failure)
        }
        val dispatch: PendingAction
        synchronized(lock) {
            if (closed || callbackFailure != null || ticket.generation != generation || ticket.context()
                    .cancellation.isCancelled()
            ) return rejectTicketLocked(ticket, "Decision was cancelled")
            if (ticket.context().isExpired(clock.instant())) return rejectTicketLocked(ticket, "Decision expired")
            if (inFlight != null) return rejectTicketLocked(ticket, "An action is awaiting explicit resolution")
            dispatch = StrategyRunner.PendingAction(ticket)
            inFlight = dispatch
            dispatch.context = DispatchContext(
                id, action.action, ticket.sourceContext, observation,
                BooleanSupplier { isActive(dispatch) }, clock, action.confirmationTimeout, action.confirmation,
                action.interaction, executionDeadline, action.strictMode, ticket.surrender
            )
            if (timeoutNanos != null) dispatch.timeout = deadlines.schedule(
                Runnable {
                    if (isActive(dispatch)) try {
                        val result = executor.timeoutResult(checkNotNull(dispatch.context))
                        if (result == null) finishAction(dispatch, ActionResult(id, ActionResult.StatusEnum.TIMED_OUT, "动作执行超时"))
                        else {
                            require(
                                result.actionId == id && result.status in setOf(
                                    ActionResult.StatusEnum.REJECTED,
                                    ActionResult.StatusEnum.UNKNOWN
                                )
                            ) {
                                "执行超时只能返回当前动作的拒绝或未知结果"
                            }
                            finishAction(dispatch, result)
                        }
                    } catch (failure: Throwable) {
                        failAction(dispatch, failure)
                    }
                },
                timeoutNanos, TimeUnit.NANOSECONDS
            )
        }
        // 释放运行器锁后再调用宿主代码或完成外部任务，避免回调在锁内重入。
        try {
            val rejection = try {
                dispatch.context!!.validateBeforeSend().orElse(null)
            } catch (failure: Exception) {
                "动作发送前检查失败：${failure.message ?: failure.javaClass.simpleName}"
            }
            if (rejection != null) {
                finishAction(dispatch, ActionResult(id, ActionResult.StatusEnum.REJECTED, rejection))
            } else {
                val execution = Objects.requireNonNull<CompletionStage<ActionResult>>(
                    executor.execute(checkNotNull(dispatch.context)),
                    "Executor returned null"
                )
                execution.whenComplete { result, error ->
                    if (error != null) failAction(dispatch, error)
                    else try {
                        val outcome = requireNotNull(result) { "执行器未返回动作结果" }
                        require(outcome.actionId == id) { "执行器返回了其他动作的结果：${outcome.actionId}" }
                        finishAction(dispatch, outcome)
                    } catch (failure: Throwable) {
                        failAction(dispatch, failure)
                    }
                }
            }
        } catch (error: Throwable) {
            failAction(dispatch, error)
        }
        return dispatch.result.minimalCompletionStage()
    }

    private fun isActive(action: PendingAction): Boolean {
        synchronized(lock) {
            return !closed && callbackFailure == null && inFlight == action && !action.reported && action.ticket.generation == generation
        }
    }

    private fun finishAction(action: PendingAction, result: ActionResult) {
        val observed = observedVersion()
        synchronized(lock) {
            if (inFlight != action || action.reported) return
            action.reported = true
            if (!closed) feedbackLocked(action.ticket, result, observed)
            if (result.status == ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE)
                suspendedActions[result.actionId] = action
            if (result.status != ActionResult.StatusEnum.SENT) inFlight = null
        }
        action.timeout?.cancel(false)
        action.result.complete(result)
    }

    private fun failAction(action: PendingAction, error: Throwable) {
        val cause = StrategyFailureReporter.unwrap(error)
        if (cause is Exception) {
            finishAction(action, ActionResult(
                action.ticket.context().decisionId, ActionResult.StatusEnum.UNKNOWN,
                "动作执行失败，结果未知：${cause.message ?: cause.javaClass.simpleName}",
            ))
            return
        }
        synchronized(lock) {
            if (inFlight != action || action.reported) return
            action.reported = true
            inFlight = null
        }
        action.timeout?.cancel(false)
        log.error(
            actionLog,
            "策略动作执行失败：actionId=${action.ticket.context().decisionId}，" +
                    "action=${(action.ticket.decision() as Decision.Action).action}，detail=${error.message}",
            error
        )
        action.result.completeExceptionally(error)
    }

    /** 关联当前会话动作的终态结果；未知和超时也结束本次动作，不推定成功。 */
    fun observeResolution(actionId: String, status: ActionResult.StatusEnum): Boolean =
        observeResolution(ActionResult(actionId, status, "宿主观测到动作结果"))

    fun observeResolution(outcome: ActionResult): Boolean {
        require(resolved(outcome.status)) { "动作终态不能是 SENT" }
        val action: PendingAction
        val observed = observedVersion()
        synchronized(lock) {
            val current = inFlight?.takeIf { it.context!!.actionId() == outcome.actionId }
                ?: suspendedActions[outcome.actionId] ?: return false
            action = current
            action.reported = true
            if (!closed) feedbackLocked(action.ticket, outcome, observed)
            if (outcome.status == ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE)
                suspendedActions[outcome.actionId] = action
            else suspendedActions.remove(outcome.actionId)
            if (inFlight === action) inFlight = null
        }
        action.timeout?.cancel(false)
        action.result.complete(outcome)
        return true
    }

    /** 开始或反馈回调失败时异常完成；否则在清理结束后正常完成。 */
    fun callbackFailure(): CompletionStage<Void> {
        return callbackFailureResult.minimalCompletionStage()
    }

    /** 清理排在已接收的反馈之后，且不会与其他插件回调并发执行。 */
    fun closeAsync(reason: SessionEnd.ReasonEnum = SessionEnd.ReasonEnum.HOST_CLOSED): CompletionStage<Void> {
        val snapshot = try {
            observedSnapshot()
        } catch (error: Throwable) {
            return closeAsync(SessionEnd(reason, null)).thenCompose { CompletableFuture.failedFuture(error) }
        }
        return closeAsync(SessionEnd(reason, snapshot))
    }

    fun closeAsync(ending: SessionEnd): CompletionStage<Void> {
        Objects.requireNonNull<SessionEnd?>(ending, "ending")
        val previous: PendingDecision?
        val action: PendingAction?
        synchronized(lock) {
            if (closed) return closedResult.minimalCompletionStage()
            closed = true
            previous = invalidateLocked()
            action = inFlight
            action?.reported = true
            inFlight = null
            suspendedActions.clear()
            worker.execute(Runnable { finishClose(ending!!) })
            worker.shutdown()
            deadlines.shutdown()
        }
        stop(previous, CancellationException("Strategy is closed"))
        action?.timeout?.cancel(false)
        action?.result?.completeExceptionally(CancellationException("策略会话已关闭"))
        return closedResult.minimalCompletionStage()
    }

    private fun finishClose(ending: SessionEnd) {
        var failure: Throwable?
        synchronized(lock) { failure = callbackFailure }
        try {
            session.onSessionEnd(ending)
        } catch (error: Throwable) {
            failure = combine(failure, error)
        }
        try {
            session.close()
        } catch (error: Throwable) {
            failure = combine(failure, error)
        }
        if (failure == null) closedResult.complete(null)
        else closedResult.completeExceptionally(failure)
        if (callbackFailure == null) callbackFailureResult.complete(null)
    }

    /** 必须持锁调用，使结果接收与关闭操作保持确定的先后顺序。 */
    private fun feedbackLocked(ticket: DecisionTicket, result: ActionResult, observed: StateVersion?) {
        if (ticket.surrender != null) return
        val action = ticket.decision() as? Decision.Action ?: return
        val feedback = ActionFeedback(
            ticket.context().decisionId, result.actionId, action.action,
            ticket.sourceContext.snapshot.version, observed,
            ActionFeedback.StatusEnum.valueOf(result.status.name), result.detail, result.evidence, result.submittedTargetCount
        )
        worker.execute(Runnable callback@{
            synchronized(lock) { if (callbackFailure != null) return@callback }
            try {
                session.onActionFeedback(feedback)
            } catch (error: Throwable) {
                log.error(pluginLog, "策略动作反馈回调失败", error)
            }
        })
    }

    private fun rejectTicketLocked(ticket: DecisionTicket, reason: String): CompletionStage<ActionResult> {
        val result = ActionResult(ticket.context().decisionId, ActionResult.StatusEnum.REJECTED, reason)
        // 锁内不调用状态供应器；此时仅确定决策来源版本，当前观测版本仍未知。
        if (!closed && callbackFailure == null) feedbackLocked(ticket, result, null)
        return CompletableFuture.completedFuture<ActionResult>(result)
    }

    private fun failCallback(error: Throwable) {
        val previous: PendingDecision?
        synchronized(lock) {
            if (callbackFailure != null) return
            callbackFailure = error
            previous = invalidateLocked()
        }
        callbackFailureResult.completeExceptionally(error)
        stop(previous, error)
    }

    private fun observedSnapshot(): GameSnapshot =
        requireNotNull(observation.get()) { "Observation is unavailable" }.snapshot

    private fun observedVersion(): StateVersion? = try {
        observation.get()?.snapshot?.version
    } catch (failure: Exception) {
        log.warn(actionLog, "读取动作反馈的观测版本失败", failure)
        null
    }

    override fun close() {
        closeAsync()
    }

    private fun delayNanos(deadline: Instant): Long = max(0, Duration.between(clock.instant(), deadline).toNanos())

    private class PendingDecision(
        generation: Long,
        context: DecisionContext,
        signal: AtomicBoolean,
        val config: PluginContext
    ) {
        val generation: Long
        val context: DecisionContext
        val signal: AtomicBoolean
        val result: CompletableFuture<DecisionTicket> = CompletableFuture<DecisionTicket>()
        var task: Future<*>? = null
        var timeout: ScheduledFuture<*>? = null
        var settled: Boolean = false

        init {
            this.generation = generation
            this.context = context
            this.signal = signal
        }
    }

    private class PendingAction(ticket: DecisionTicket) {
        val ticket: DecisionTicket
        val result: CompletableFuture<ActionResult> = CompletableFuture<ActionResult>()
        var context: DispatchContext? = null
        var timeout: ScheduledFuture<*>? = null
        var reported: Boolean = false

        init {
            this.ticket = ticket
        }
    }

    companion object {
        private fun combine(first: Throwable?, second: Throwable): Throwable {
            if (first == null) return second
            if (first !== second) first.addSuppressed(second)
            return first
        }

        private fun resolved(status: ActionResult.StatusEnum?): Boolean {
            return status != null && status != ActionResult.StatusEnum.SENT
        }

        private fun rejected(id: String, reason: String): CompletionStage<ActionResult> {
            return CompletableFuture.completedFuture<ActionResult>(
                ActionResult(
                    id,
                    ActionResult.StatusEnum.REJECTED,
                    reason
                )
            )
        }

        private fun daemon(runnable: Runnable, name: String): Thread {
            val thread = Thread(runnable, name)
            thread.setDaemon(true)
            return thread
        }
    }
}
