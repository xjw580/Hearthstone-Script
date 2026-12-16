package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.runtime.StrategyFailureReporter
import club.xiaojiawei.hs.runtime.StrategyFailureReporter.Companion.unwrap
import club.xiaojiawei.hs.runtime.loader.PluginCatalog
import club.xiaojiawei.hs.sdk.PluginContext
import club.xiaojiawei.hs.sdk.StrategyFactory
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors

/**
 * 选中插件的所有权独立于应用全局状态。安装、配置通知及关闭共用一条
 * 异步序列。构造控制器不会初始化 ConfigUtil、原生输入
 * 或 JavaFX 工具包。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginExecutionController(
    private val openHost: (Set<String>) -> CompletionStage<PluginHost>,
    private val createInput: () -> DesktopInput,
    private val readSelection: () -> Selection?,
    private val persistSelection: (Selection) -> Unit,
    private val validateSelectionAllowed: () -> Unit,
    private val canRun: () -> Boolean,
    private val readDisabledPlugins: () -> Set<String>,
    private val persistDisabledPlugins: (Set<String>) -> Unit,
    onFailure: (Throwable) -> Unit = {},
    private val createBridge: (StrategyFactory, PluginContext, DesktopInput) -> GameExecutionBridge =
        { factory, config, input -> DesktopGameExecution.create(factory, config, input) },
    private val canRecover: () -> Boolean = canRun,
) {
    data class Selection(val pluginId: String, val factoryId: String)
    private data class Binding(val selection: Selection, val bridge: GameExecutionBridge)

    private val stateLock = Any()
    internal val automaticRecoveryAllowed: Boolean
        get() = synchronized(stateLock) { active && !closing && !debugRequested && binding != null && canRecover() }
    private val lifecycle = Executors.newSingleThreadExecutor { task ->
        Thread(task, "desktop-plugin-lifecycle").apply { isDaemon = true }
    }
    private var tail: CompletionStage<Void> = CompletableFuture.completedFuture(null)
    private var loading: CompletionStage<PluginHost>? = null // 仅由生命周期队列访问
    @Volatile
    private var binding: Binding? = null
    @Volatile
    private var active = false
    @Volatile
    private var inputSuspended = false
    @Volatile
    private var closing = false
    @Volatile
    private var debugRequested = false
    @Volatile
    var debugSession: GameDebugSession? = null
        private set
    private val failures = StrategyFailureReporter(onFailure)
    private var closeResult: CompletableFuture<Void>? = null // 由 stateLock 保护

    val currentSelection: Selection? get() = if (active) binding?.selection else null
    val statusText: String get() = failures.message.ifBlank { binding?.bridge?.detail.orEmpty() }

    fun openManagement(): CompletionStage<PluginManagementSession> = enqueue {
        host().thenApplyAsync({ loaded ->
            checkOpen()
            loaded.openManagement()
        }, lifecycle)
    }

    /** 元数据读取与插件发现、配置变更使用同一生命周期队列。 */
    fun strategyCatalog(): CompletionStage<List<StrategyCatalogEntry>> = enqueue {
        host().thenApplyAsync({ loaded ->
            checkOpen()
            loaded.catalog.plugins().values.filter { it.isEnabled() }.flatMap { plugin ->
                plugin.strategyDescriptors().values.map { StrategyCatalogEntry(plugin.descriptor().id, it) }
            }.sortedBy { it.key }
        }, lifecycle)
    }

    fun select(next: Selection): CompletionStage<Void> = enqueue {
        validateSelectionAllowed()
        host().thenAcceptAsync({ loaded ->
            val plugin = requireNotNull(loaded.catalog.plugins()[next.pluginId]) { "未找到策略插件：${next.pluginId}" }
            check(plugin.isEnabled()) { "插件已禁用：${next.pluginId}" }
            require(next.factoryId in plugin.strategyDescriptors()) { "未找到策略：${next.factoryId}" }
            persistSelection(next)
            failures.reset()
        }, lifecycle)
    }

    fun isPluginEnabled(pluginId: String): Boolean =
        readDisabledPlugins().none { it.equals(pluginId, ignoreCase = true) }

    fun setPluginEnabled(pluginId: String, enabled: Boolean): CompletionStage<Boolean> = enqueue {
        if (!PluginCatalog.canSetEnabled(pluginId, enabled, binding?.selection?.pluginId) { active && canRun() }) {
            return@enqueue CompletableFuture.completedFuture(false)
        }
        host().thenApplyAsync({ loaded ->
            val plugin = requireNotNull(loaded.catalog.plugins()[pluginId]) { "未找到策略插件：$pluginId" }
            val disabled = readDisabledPlugins().toMutableSet()
            disabled.removeIf { it.equals(pluginId, ignoreCase = true) }
            if (!enabled) disabled.add(pluginId)
            persistDisabledPlugins(disabled)
            plugin.setEnabled(enabled)
            true
        }, lifecycle)
    }

    /** 结束旧会话并为下一局安装策略。 */
    fun prepareNextGame(next: Selection, isCurrent: () -> Boolean): CompletionStage<Void> {
        synchronized(stateLock) {
            if (!isCurrent()) return CompletableFuture.failedFuture(CancellationException("策略准备任务已失效"))
            if (debugRequested) return CompletableFuture.completedFuture(null)
            active = true
        }
        return startSelected({ next }, isCurrent)
    }

    fun start(): CompletionStage<Void> {
        synchronized(stateLock) {
            if (closing) return CompletableFuture.failedFuture(IllegalStateException("插件宿主正在关闭"))
            if (debugRequested) return CompletableFuture.completedFuture(null)
            active = true
            inputSuspended = false
        }
        return startSelected(readSelection) { active && !debugRequested }
    }

    /** 立即撤销执行权限，桥接器自行保护并发配置切换。 */
    fun pause(): CompletionStage<Void> {
        val result: CompletionStage<Void> = synchronized(stateLock) {
            active = false
            if (closing) return closeResult?.minimalCompletionStage() ?: CompletableFuture.completedFuture<Void>(null)
            try {
                val debugClosed = endDebug()
                val paused = binding?.bridge?.pauseAsync() ?: CompletableFuture.completedFuture<Void>(null)
                CompletableFuture.allOf(debugClosed.toCompletableFuture(), paused.toCompletableFuture())
            } catch (failure: Throwable) {
                CompletableFuture.failedFuture<Void>(failure)
            }
        }
        result.whenComplete { _, failure -> if (failure != null) failures.report(failure) }
        return result
    }

    fun observe(frame: GameLogSession.Frame, identity: LocalPlayerResolver.Resolution, caughtUp: Boolean = true) {
        debugSession?.observe(frame, identity)
        val bridge = binding?.bridge ?: return
        bridge.observe(frame, identity, caughtUp)
        failures.observe(bridge.status.failure())
    }

    fun inputUnavailable() {
        endDebug()
        binding?.bridge?.inputUnavailable()
    }

    fun suspendInput(revokeInput: () -> Boolean = { true }): CompletionStage<Void> = synchronized(stateLock) {
        if (!revokeInput()) return CompletableFuture.failedFuture(CancellationException("策略挂起任务已失效"))
        inputSuspended = true
        val debugClosed = endDebug()
        binding?.bridge?.inputUnavailable()
        val paused = binding?.bridge?.pauseAsync() ?: CompletableFuture.completedFuture<Void>(null)
        CompletableFuture.allOf(debugClosed.toCompletableFuture(), paused.toCompletableFuture())
    }

    fun resumeInput(allowInput: () -> Boolean = { true }): Unit = synchronized(stateLock) {
        if (active && !closing && !debugRequested && allowInput() && canRun()) {
            inputSuspended = false
            binding?.bridge?.start()
        }
    }

    /**
     * 停止自动策略并等待输入退出，随后建立独立的手动会话。
     */
    fun beginDebug(): CompletionStage<GameDebugSession> {
        synchronized(stateLock) {
            if (closing || debugRequested) return CompletableFuture.failedFuture(
                IllegalStateException("调试会话已开启或宿主正在关闭")
            )
            debugRequested = true
            active = false
        }
        return enqueue {
            val paused = binding?.bridge?.pauseAsync() ?: CompletableFuture.completedFuture<Void>(null)
            paused.thenApplyAsync({
                synchronized(stateLock) {
                    check(debugRequested && !closing) { "调试已取消" }
                    GameDebugSession { factory -> createBridge(factory, PluginContext(emptyMap()), createInput()) }
                        .also { debugSession = it; it.start() }
                }
            }, lifecycle)
        }.whenComplete { _, failure ->
            if (failure != null) synchronized(stateLock) { debugRequested = false }
        }
    }

    fun endDebug(): CompletionStage<Void> = synchronized(stateLock) {
        debugRequested = false
        val previous = debugSession
        val result = previous?.closeAsync() ?: CompletableFuture.completedFuture<Void>(null)
        if (previous != null) {
            enqueue(allowClosing = true) {
                result.thenRun { if (debugSession === previous) debugSession = null }
            }
        } else result
    }

    private fun startSelected(selection: () -> Selection?, isCurrent: () -> Boolean): CompletionStage<Void> = enqueue {
        if (!isCurrent()) return@enqueue CompletableFuture.failedFuture(CancellationException("策略准备任务已失效"))
        val previous = binding
        (previous?.bridge?.closeAsync() ?: CompletableFuture.completedFuture(null)).thenComposeAsync({
            synchronized(stateLock) { binding = null }
            checkOpen()
            if (!isCurrent()) throw CancellationException("策略准备任务已失效")
            val next = if (canRecover()) selection() else null
            if (next == null) return@thenComposeAsync CompletableFuture.completedFuture<Void>(null)
            host().thenComposeAsync({ loaded ->
                if (!isCurrent()) throw CancellationException("策略准备任务已失效")
                val plugin =
                    requireNotNull(loaded.catalog.plugins()[next.pluginId]) { "未找到策略插件：${next.pluginId}" }
                check(plugin.isEnabled()) { "插件已禁用：${next.pluginId}" }
                val factory = requireNotNull(plugin.strategies()[next.factoryId]) { "未找到策略：${next.factoryId}" }
                val candidate = createBridge(factory, plugin.context(), createInput())
                try {
                    synchronized(stateLock) {
                        checkOpen()
                        if (!isCurrent()) throw CancellationException("策略准备任务已失效")
                        if (active && !inputSuspended && !debugRequested && canRun()) candidate.start()
                        binding = Binding(next, candidate)
                        failures.reset()
                    }
                    CompletableFuture.completedFuture<Void>(null)
                } catch (failure: Throwable) {
                    candidate.closeAsync().handle<Void> { _, cleanup ->
                        if (cleanup != null && cleanup !== failure) failure.addSuppressed(unwrap(cleanup))
                        throw CompletionException(failure)
                    }
                }
            }, lifecycle)
        }, lifecycle)
    }

    private fun host(): CompletionStage<PluginHost> {
        checkOpen()
        return loading?.takeUnless { it.toCompletableFuture().isCompletedExceptionally }
            ?: openHost(readDisabledPlugins()).thenApplyAsync({ loaded ->
                // 当前已处于顺序执行的关闭命令中，再入队会形成自等待。
                loaded.stopGames = { binding?.bridge?.closeAsync() ?: CompletableFuture.completedFuture(null) }
                loaded
            }, lifecycle).also { loading = it }
    }

    fun closeAsync(): CompletionStage<Void> = synchronized(stateLock) {
        closeResult?.let { return it.minimalCompletionStage() }
        closing = true
        active = false
        val result = CompletableFuture<Void>()
        closeResult = result
        // 立即停止输入，等待先前的安装和配置命令执行完毕。
        val paused = try {
            val debugClosed = endDebug()
            val stopped = binding?.bridge?.pauseAsync() ?: CompletableFuture.completedFuture<Void>(null)
            CompletableFuture.allOf(debugClosed.toCompletableFuture(), stopped.toCompletableFuture())
        } catch (failure: Throwable) {
            CompletableFuture.failedFuture<Void>(failure)
        }
        enqueue(allowClosing = true) {
            paused.thenComposeAsync({
                loading?.thenComposeAsync({ it.closeAsync() }, lifecycle)
                    ?: CompletableFuture.completedFuture(null)
            }, lifecycle)
        }.whenComplete { _, failure ->
            if (failure == null) result.complete(null) else result.completeExceptionally(unwrap(failure))
            lifecycle.shutdown()
        }
        result.minimalCompletionStage()
    }

    private fun checkOpen() {
        check(!closing) { "插件宿主正在关闭" }
    }

    private fun <T> enqueue(allowClosing: Boolean = false, action: () -> CompletionStage<T>): CompletionStage<T> =
        synchronized(stateLock) {
            if (closing && !allowClosing) return CompletableFuture.failedFuture(IllegalStateException("插件宿主正在关闭"))
            val scheduled = tail.thenComposeAsync({
                try {
                    if (!allowClosing) checkOpen()
                    action()
                } catch (failure: Throwable) {
                    CompletableFuture.failedFuture(failure)
                }
            }, lifecycle)
            val reported = scheduled.whenComplete { _, failure ->
                if (failure != null && unwrap(failure) !is CancellationException) failures.report(failure)
            }
            tail = reported.handle<Void> { _, _ -> null }
            reported.toCompletableFuture().minimalCompletionStage()
        }

}
