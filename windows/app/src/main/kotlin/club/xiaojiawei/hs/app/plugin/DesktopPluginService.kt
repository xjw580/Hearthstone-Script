package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.catalog.CardCatalog
import club.xiaojiawei.hs.app.catalog.CardDatabaseService
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.status.GameStatisticsState
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.runtime.SurrenderPolicy
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.runtime.StrategyFailureReporter
import club.xiaojiawei.hs.app.consts.CONFIG_PATH
import club.xiaojiawei.hs.app.consts.PLUGIN_PATH
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletionStage
import java.util.concurrent.CompletableFuture

/**
 * 插件由应用统一持有，管理窗口借用其生命周期，已验证观测驱动选中的策略。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object DesktopPluginService {
    private val surrender = SurrenderPolicy(
        settings = { DesktopSurrenderSettings.current },
        statistics = { GameStatisticsState.totals.surrender },
        mode = { UnifiedStrategyManager.activePlan?.mode },
    )

    data class Selection(val pluginId: String, val factoryId: String) {
        init {
            require(listOf(pluginId, factoryId).all { it.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")) }) {
                "统一策略选择配置无效，请在插件页面重新选择"
            }
        }

        fun encode() = "$pluginId/$factoryId"

        companion object {
            fun decode(value: String): Selection {
                val ids = value.split('/')
                require(ids.size == 2) {
                    "统一策略选择配置无效，请在插件页面重新选择"
                }
                return Selection(ids[0], ids[1])
            }
        }
    }

    private val controller = PluginExecutionController(
        openHost = { disabledIds ->
            PluginHost.openAsync(
                Path.of(PLUGIN_PATH, "strategies"),
                Path.of(CONFIG_PATH, "strategy-plugins"),
                disabledIds = disabledIds,
                cardCatalog = {
                    if (!ScriptStatus.aotMode) CardDatabaseService.catalog().toCompletableFuture().join()
                    CardCatalog.default()
                },
            )
        },
        createInput = { NativeDesktopInput() },
        createBridge = { factory, config, input ->
            val settings = ActionConfirmationSettings()
            DesktopGameExecution.create(
                factory, config, input, defaultConfirmation = {
                    settings.resolve(it, null)
                }, visualConfirmations = OpenCvVisualConfirmations(), requestGate = DesktopRequestGate.shared,
                defaultInteraction = { settings.resolveInteraction(it, null) },
                surrender = surrender.takeUnless { factory.id() == GameDebugSession.FACTORY_ID },
                operationConfirmationTimeout = { settings.resolveTimeout(it, null) },
                defaultConfirmationTimeout = {
                    Duration.ofSeconds(ConfigUtil.getInt(ConfigEnum.ACTION_CONFIRMATION_TIMEOUT).toLong())
                })
        },
        readSelection = {
            if (configured || WorkAccountCoordinator.activeRule?.strategyId != null || UnifiedStrategyManager.activePlan != null)
                UnifiedStrategyManager.effectivePlan().selection().toExecutionSelection()
            else null
        },
        persistSelection = { ConfigUtil.putString(ConfigEnum.ENGINE_STRATEGY, it.toDesktopSelection().encode()) },
        validateSelectionAllowed = {
            check(PauseStatus.isPause) { "请先暂停自动操作再切换策略" }
        },
        canRun = {
            WorkAccountCoordinator.strategyInputAllowed && ConfigUtil.getBoolean(ConfigEnum.STRATEGY)
        },
        canRecover = {
            WorkAccountCoordinator.inputAllowed && ConfigUtil.getBoolean(ConfigEnum.STRATEGY)
        },
        readDisabledPlugins = {
            ConfigUtil.getString(ConfigEnum.DISABLED_PLUGINS).split(',').filter { it.isNotEmpty() }.toSet()
        },
        persistDisabledPlugins = {
            ConfigUtil.putString(ConfigEnum.DISABLED_PLUGINS, it.sorted().joinToString(","))
        },
        onFailure = StrategyFailureReporter::logStopped,
    )

    val configured: Boolean get() = ConfigUtil.getString(ConfigEnum.ENGINE_STRATEGY).isNotBlank()
    internal val automaticRecoveryAllowed: Boolean get() = controller.automaticRecoveryAllowed
    val configuredSelection: Selection?
        get() = ConfigUtil.getString(ConfigEnum.ENGINE_STRATEGY)
            .takeIf { it.isNotBlank() }?.let(Selection::decode)
    val currentSelection: Selection? get() = controller.currentSelection?.toDesktopSelection() ?: configuredSelection
    val statusText: String
        get() = controller.debugSession?.takeUnless { it.isClosed }?.let { "调试模式：${it.detail}" }
            ?: controller.statusText.ifBlank {
                if (configured) "已选择统一策略，等待日志监听启动" else "尚未选择统一策略"
            }

    fun openManagement(): CompletionStage<PluginManagementSession> = controller.openManagement()
    fun strategyCatalog(): CompletionStage<List<StrategyCatalogEntry>> = controller.strategyCatalog()

    fun isPluginEnabled(pluginId: String): Boolean = controller.isPluginEnabled(pluginId)

    fun setPluginEnabled(pluginId: String, enabled: Boolean): CompletionStage<Boolean> =
        controller.setPluginEnabled(pluginId, enabled).thenCompose { changed ->
            if (changed) UnifiedStrategyManager.refresh().thenApply { true }
            else CompletableFuture.completedFuture(false)
        }

    /** 用户选择的默认策略。 */
    fun select(next: Selection): CompletionStage<Void> = controller.select(next.toExecutionSelection()).thenRun {
        UnifiedStrategyManager.selectionChanged()
    }

    internal fun prepareNextGame(next: Selection, isCurrent: () -> Boolean): CompletionStage<Void> =
        controller.prepareNextGame(next.toExecutionSelection(), isCurrent)

    fun start() {
        controller.start()
        if (ScriptStatus.aotMode || !ConfigUtil.getBoolean(ConfigEnum.STRATEGY)) return
        CompletableFuture.supplyAsync {
            val settings = ActionConfirmationSettings()
            ConfirmationOperationEnum.entries.any { it.supportsIdentity && settings.defaults(it).checkIdentity }
        }.thenCompose { required ->
            if (required) CardDatabaseService.prepareArtwork() else CompletableFuture.completedFuture(null)
        }.whenComplete { _, failure ->
            if (failure != null) log.warn(failure) { "预加载卡牌身份确认所需的原画索引失败" }
        }
    }

    fun observe(frame: GameLogSession.Frame, identity: LocalPlayerResolver.Resolution, caughtUp: Boolean = true) {
        controller.observe(frame, identity, caughtUp)
    }

    fun inputUnavailable() {
        controller.inputUnavailable()
    }

    internal fun suspendInput(attempt: Long): CompletionStage<Void> =
        controller.suspendInput { WorkAccountCoordinator.setStrategyInputAllowed(attempt, false) }

    internal fun resumeInput(attempt: Long) =
        controller.resumeInput { WorkAccountCoordinator.setStrategyInputAllowed(attempt, true) }

    fun pause() {
        controller.pause()
    }

    fun beginDebug(): CompletionStage<GameDebugSession> = controller.beginDebug()

    fun endDebug(): CompletionStage<Void> = controller.endDebug()

    fun closeAsync(): CompletionStage<Void> = controller.closeAsync()

    private fun Selection.toExecutionSelection() = PluginExecutionController.Selection(pluginId, factoryId)
    private fun PluginExecutionController.Selection.toDesktopSelection() = Selection(pluginId, factoryId)
}
