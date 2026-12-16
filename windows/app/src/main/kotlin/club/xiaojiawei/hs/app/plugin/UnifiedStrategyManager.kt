package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.host.GamePlan
import club.xiaojiawei.hs.host.GamePlanLifecycle
import club.xiaojiawei.hs.host.WorkRule
import club.xiaojiawei.hs.sdk.RunModeEnum
import javafx.beans.property.ReadOnlyObjectWrapper
import javafx.collections.FXCollections
import java.util.concurrent.CompletionStage

/**
 * 主窗口、工作规则和大厅导航共享策略目录。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object UnifiedStrategyManager {
    private val entries = FXCollections.observableArrayList<StrategyCatalogEntry>()
    val strategies = FXCollections.unmodifiableObservableList(entries)
    private val selected = ReadOnlyObjectWrapper<StrategyCatalogEntry?>()
    val selectedProperty = selected.readOnlyProperty

    @Volatile
    private var configuredMode = GamePlan.configuredMode(ConfigUtil.getString(ConfigEnum.DEFAULT_RUN_MODE))
    private val mode = ReadOnlyObjectWrapper<RunModeEnum?>(configuredMode)
    val runModeProperty = mode.readOnlyProperty

    @Volatile
    private var snapshot = emptyList<StrategyCatalogEntry>()

    private val preparationLock = Any()

    internal val plans = GamePlanLifecycle<StrategyRunPlan>(PauseStatus.work.runtime)

    val activePlan: StrategyRunPlan? get() = plans.current?.plan

    fun refresh(): CompletionStage<Void> = DesktopPluginService.strategyCatalog().thenAccept { catalog ->
        snapshot = catalog.toList()
        runUI { entries.setAll(catalog); selectionChanged() }
    }

    fun selectionChanged() {
        val configured = DesktopPluginService.configuredSelection
        runUI { selected.set(snapshot.find { it.pluginId == configured?.pluginId && it.factoryId == configured.factoryId }) }
    }

    fun select(entry: StrategyCatalogEntry): CompletionStage<Void> {
        return DesktopPluginService.select(DesktopPluginService.Selection(entry.pluginId, entry.factoryId))
    }

    fun selectMode(next: RunModeEnum?) {
        check(PauseStatus.isPause) { "请先暂停自动操作再切换运行模式" }
        clearActivePlan()
        configuredMode = next
        mode.set(next)
        ConfigUtil.putString(ConfigEnum.DEFAULT_RUN_MODE, next?.name.orEmpty())
    }

    /**
     * 根据当前策略与工作规则生成运行计划。
     */
    fun effectivePlan(): StrategyRunPlan = activePlan ?: resolvePlan(WorkAccountCoordinator.activeRule)

    private fun resolvePlan(rule: WorkRule<*, *>?): StrategyRunPlan {
        val configured = DesktopPluginService.configuredSelection
        return try {
            StrategyRunPlan.resolve(
                snapshot, configured?.let { "${it.pluginId}/${it.factoryId}" }, configuredMode,
                ConfigExUtil.getChooseDeckPos().toSet(), rule
            )
        } catch (failure: IllegalArgumentException) {
            throw AutomationBlockedException(failure.message.orEmpty(), failure)
        } catch (failure: IllegalStateException) {
            throw AutomationBlockedException(failure.message.orEmpty(), failure)
        }
    }

    internal fun clearActivePlan() = plans.clear()

    /**
     * 大厅在选牌组或开始匹配前等待策略会话安装完成。
     */
    fun prepareNextGame(): StrategyRunPlan = synchronized(preparationLock) {
        val scope = WorkAccountCoordinator.checkMatching()
        val prepared = plans.reusableInLobby(scope) {
            val screen = Mode.requestScreen()
            screen.current != null && screen.current != ModeEnum.GAMEPLAY && screen.pending == null
        }
        if (prepared != null) return prepared.plan
        val next = resolvePlan(scope.rule)
        DesktopPluginService.prepareNextGame(next.selection()) { WorkAccountCoordinator.isPlanCurrent(scope) }
            .toCompletableFuture().join()
        WorkAccountCoordinator.confirmPlan(scope, next).plan
    }
}
