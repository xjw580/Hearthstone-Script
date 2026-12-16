package club.xiaojiawei.hs.testkit

import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.log.LogRecord
import club.xiaojiawei.hs.log.OptionsManifest
import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.DecisionTicket
import club.xiaojiawei.hs.runtime.Observation
import club.xiaojiawei.hs.runtime.StrategyRunner
import club.xiaojiawei.hs.sdk.ApiVersion
import club.xiaojiawei.hs.sdk.ConfigView
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.HostServices
import club.xiaojiawei.hs.sdk.PluginContext
import club.xiaojiawei.hs.sdk.RequestKindEnum
import club.xiaojiawei.hs.sdk.SessionEnd
import club.xiaojiawei.hs.sdk.StrategyFactory
import club.xiaojiawei.hs.sdk.StrategyPlugin
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * 无界面集成工具：完整 Power 记录 → 快照 → 插件 → 虚拟派发。
 * 测试输入预期日志反馈后显式确认。测试或宿主线程应等待 closeAsync 观察清理结果，
 * 插件回调不得等待自身关闭；本工具不加载生产插件，也不驱动游戏。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class VirtualGameHarness(
    private val plugin: StrategyPlugin,
    strategyId: String,
    sessionId: String,
    private val playerId: Int,
    private val clock: Clock,
    context: PluginContext,
) {
    private val input = GameLogSession(sessionId)
    private val observation = AtomicReference(Observation(input.snapshot(), false))
    private val factory: StrategyFactory
    private var runner: StrategyRunner
    private val executor = VirtualActionExecutor()
    private val lifecycle = Executors.newSingleThreadExecutor { task -> Thread(task, "testkit-plugin-lifecycle").apply { isDaemon = true } }
    private var sequence = 0L
    private var powerSource = "Power"
    private val decisionIds = hashSetOf<String>()
    private val configValues = AtomicReference(context.config.snapshot())
    private val configuration = PluginContext(
        ConfigView { configValues.get() },
        rules = { plugin.rules().withFallback(context.rules) },
        services = context.services
    )
    private var configurationUpdate: CompletableFuture<Void>? = null
    private var sessionFailure: Throwable? = null
    private var runnerShutdown: CompletableFuture<Void>? = null
    private var lastSessionEnd: CompletableFuture<Void>? = null
    private var closed = false
    private var closeResult: CompletableFuture<Void>? = null

    constructor(plugin: StrategyPlugin, strategyId: String, sessionId: String, playerId: Int, clock: Clock, config: Map<String, String>) :
        this(plugin, strategyId, sessionId, playerId, clock, PluginContext(config))

    /** 注入纯宿主服务替身，不加载桌面宿主。 */
    constructor(plugin: StrategyPlugin, strategyId: String, sessionId: String, playerId: Int, clock: Clock,
                config: Map<String, String>, services: HostServices) :
        this(plugin, strategyId, sessionId, playerId, clock, PluginContext(config).withServices(services))

    init {
        try {
            val definition = plugin.definition()
            val descriptor = definition.descriptor()
            require(ApiVersion.CURRENT.supports(descriptor.requiredApi())) {
                "Plugin requires API ${descriptor.requiredApi()}; test host provides ${ApiVersion.CURRENT}"
            }
            require(playerId > 0) { "playerId must be positive" }
            val factories = linkedMapOf<String, StrategyFactory>()
            for (candidate in definition.build().strategies) require(factories.putIfAbsent(candidate.id(), candidate) == null) {
                "Duplicate strategy id: ${candidate.id()}"
            }
            factory = requireNotNull(factories[strategyId]) { "Unknown strategy: $strategyId" }
            plugin.initialize(configuration.config, configuration.log())
            runner = createRunner(configuration)
        } catch (failure: Throwable) {
            try {
                plugin.close()
            } catch (cleanup: Throwable) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
            }
            lifecycle.shutdown()
            throw failure
        }
    }

    @Synchronized
    fun accept(completePowerLine: String): GameLogSession.Frame {
        ensureOpen()
        return accept(LogRecord(powerSource, Math.addExact(sequence, 1), completePowerLine))
    }

    /** 保留一条完整记录的来源和序号，由内核检测缺口与乱序。 */
    @Synchronized
    fun accept(record: LogRecord): GameLogSession.Frame {
        ensureOpen()
        val frame = input.accept(record)
        if (record.source.equals("Power", true) || record.source.equals("Power.log", true)) {
            powerSource = record.source
            sequence = maxOf(sequence, record.sequence())
        }
        return publish(frame)
    }

    /** 为已接收选项头提供显式记录的可信证据；不补写日志、未知关键词或未出现的行。 */
    @Synchronized
    fun acceptOptionsManifest(header: LogRecord, manifest: OptionsManifest): GameLogSession.Frame {
        ensureOpen()
        return publish(input.acceptOptionsManifest(header, manifest))
    }

    private fun publish(frame: GameLogSession.Frame): GameLogSession.Frame {
        val snapshot = frame.snapshot
        val old = observation.getAndSet(Observation(snapshot, frame.decisionReady(), frame.history)).snapshot
        when {
            snapshot.syncStatus == SyncStatusEnum.ENDED -> lastSessionEnd = retireRunner(SessionEnd(SessionEnd.ReasonEnum.GAME_ENDED, snapshot))
            old.version.sessionId != snapshot.version.sessionId -> retireRunner(SessionEnd(SessionEnd.ReasonEnum.OBSERVATION_REPLACED, snapshot))
            old.version.epoch != snapshot.version.epoch -> retireRunner(SessionEnd(SessionEnd.ReasonEnum.STATE_REBUILT, snapshot))
        }
        return frame
    }

    @Synchronized
    fun finish(): GameLogSession.Frame {
        ensureOpen()
        val frame = input.finish()
        publish(frame)
        runner.cancel()
        return frame
    }

    @Synchronized
    fun decide(kind: RequestKindEnum, decisionId: String, choiceId: Int?, budget: Duration): CompletionStage<DecisionTicket> {
        ensureOpen()
        ensureConfigurationReady()
        require(!budget.isNegative && !budget.isZero) { "Decision budget must be positive" }
        val shutdown = runnerShutdown
        if (shutdown != null) {
            if (!shutdown.isDone) return shutdown.thenCompose {
                decide(kind, decisionId, choiceId, budget)
            }
            try { shutdown.join() }
            catch (failure: CompletionException) { return CompletableFuture.failedFuture(unwrapCompletion(failure)) }
            catch (failure: CancellationException) { return CompletableFuture.failedFuture(failure) }
            val current = observation.get()
            if (!current.decisionReady() || current.snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED) {
                return CompletableFuture.failedFuture(IllegalStateException("Observation is not ready"))
            }
            runner = createRunner(configuration)
            runnerShutdown = null
        }
        if (!decisionIds.add(decisionId)) return CompletableFuture.failedFuture(IllegalArgumentException("Decision id was already used"))
        return runner.decide(kind, playerId, decisionId, choiceId, clock.instant().plus(budget)).whenComplete { _, _ ->
            synchronized(this@VirtualGameHarness) {
                if (sessionFailure != null) retireRunner(SessionEnd(SessionEnd.ReasonEnum.DECISION_FAILED, snapshot()))
            }
        }
    }

    @Synchronized
    fun execute(ticket: DecisionTicket): CompletionStage<ActionResult> {
        ensureOpen()
        ensureConfigurationReady()
        return runner.execute(ticket, executor)
    }

    /** 只有当前运行器能关联动作；已结束会话的迟到结果返回 false。 */
    @Synchronized
    fun resolve(actionId: String, status: ActionResult.StatusEnum): Boolean {
        ensureOpen()
        return runner.observeResolution(actionId, status)
    }

    fun snapshot() = observation.get().snapshot
    fun actions(): List<VirtualActionExecutor.RecordedAction> = executor.actions()
    @Synchronized fun configuration() = configuration

    /**
     * 等待最新 ENDED 观测对应的会话清理，不关闭插件或确认动作。
     * 较早的关闭原因优先；后续已就绪观测只有在清理成功后才能创建新会话。仅在测试线程等待。
     */
    @Synchronized
    fun awaitSessionEnd(): CompletionStage<Void> = lastSessionEnd?.minimalCompletionStage()
        ?: CompletableFuture.failedFuture(IllegalStateException("No ENDED observation has been accepted"))

    /**
     * 发布配置并通知插件，不结束已有策略会话。
     */
    @Synchronized
    fun updateConfig(values: Map<String, String>): CompletionStage<Void> {
        ensureOpen()
        ensureConfigurationReady()
        configValues.set(java.util.Map.copyOf(values))
        val result = CompletableFuture<Void>()
        configurationUpdate = result
        lifecycle.execute {
            val failure = try { plugin.onConfigChanged(configuration.config); null } catch (notificationFailure: Throwable) { notificationFailure }
            synchronized(this@VirtualGameHarness) {
                configurationUpdate = null
            }
            if (failure == null) result.complete(null) else result.completeExceptionally(failure)
        }
        return result.minimalCompletionStage()
    }

    /**
     * 取消工作并等待单局最终回调和关闭，再关闭插件；重复调用观察相同结果。
     * 会话清理错误优先，插件清理错误作为 suppressed 保留。本方法从不阻塞等待插件。
     */
    @Synchronized
    fun closeAsync(): CompletionStage<Void> {
        closeResult?.let { return it.minimalCompletionStage() }
        closed = true
        val result = CompletableFuture<Void>()
        closeResult = result
        val drained = (configurationUpdate ?: CompletableFuture.completedFuture(null)).handle { _, _ -> null }
            .thenCompose { retireRunner(SessionEnd(SessionEnd.ReasonEnum.HOST_CLOSED, snapshot())) }
        drained.whenCompleteAsync({ _, error ->
            var failure = unwrapCompletion(error)
            try { plugin.close() }
            catch (cleanup: Throwable) {
                if (failure == null) failure = cleanup else if (failure !== cleanup) failure.addSuppressed(cleanup)
            }
            if (failure == null) result.complete(null) else result.completeExceptionally(failure)
            lifecycle.shutdown()
        }, lifecycle)
        return result.minimalCompletionStage()
    }

    private fun createRunner(context: PluginContext): StrategyRunner {
        val strategy = GameSessionStrategy(factory, context) { failure ->
            synchronized(this@VirtualGameHarness) { if (sessionFailure == null) sessionFailure = failure }
        }
        return StrategyRunner(strategy, context, clock, observation::get).also { created ->
            created.callbackFailure().whenComplete { _, error ->
                if (error != null) synchronized(this@VirtualGameHarness) {
                    if (sessionFailure == null) sessionFailure = unwrapCompletion(error)
                    retireRunner(SessionEnd(SessionEnd.ReasonEnum.CALLBACK_FAILED, snapshot()))
                }
            }
        }
    }

    private fun unwrapCompletion(error: Throwable?): Throwable? {
        var current = error
        while (current is CompletionException && current.cause != null) current = current.cause
        return current
    }
    private fun terminal(status: ActionResult.StatusEnum) = status == ActionResult.StatusEnum.CONFIRMED || status == ActionResult.StatusEnum.REJECTED
    private fun retireRunner(ending: SessionEnd): CompletableFuture<Void> {
        val existing = runnerShutdown
        if (existing != null) return existing
        return runner.closeAsync(ending).toCompletableFuture().also { runnerShutdown = it }
    }
    private fun ensureConfigurationReady() {
        sessionFailure?.let { throw it }
    }
    private fun ensureOpen() { check(!closed) { "Harness is closed" } }
}
