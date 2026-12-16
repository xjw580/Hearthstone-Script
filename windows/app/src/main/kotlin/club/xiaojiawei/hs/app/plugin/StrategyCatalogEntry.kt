package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.strategy.mode.RunModeNavigation
import club.xiaojiawei.hs.host.GamePlan
import club.xiaojiawei.hs.host.WorkRule
import club.xiaojiawei.hs.sdk.StrategyDescriptor
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 只包含不可变的策略展示数据，不持有可执行插件或可变策略对象。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class StrategyCatalogEntry(val pluginId: String, val descriptor: StrategyDescriptor) {
    val factoryId: String get() = descriptor.id
    val key: String get() = "$pluginId/$factoryId"
    val displayName: String get() = descriptor.displayName()
    val runModes: List<RunModeEnum>
        get() = RunModeEnum.entries.filter { mode ->
            mode in RunModeNavigation.supportedModes && mode in descriptor.supportedModes
        }

    fun supports(mode: RunModeEnum): Boolean = mode in descriptor.supportedModes()
}

/**
 * 单局固定的宿主策略选择；推荐卡组码不表示客户端已选用该卡组。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class StrategyRunPlan private constructor(private val plan: GamePlan<StrategyCatalogEntry>) {
    val strategy get() = plan.strategy
    val mode get() = plan.mode
    val deckPosition get() = plan.deckPosition

    fun selection() = DesktopPluginService.Selection(strategy.pluginId, strategy.factoryId)

    companion object {
        fun resolve(
            entries: List<StrategyCatalogEntry>,
            key: String?,
            mode: RunModeEnum?,
            positions: Set<Int>,
            rule: WorkRule<*, *>? = null,
        ): StrategyRunPlan = StrategyRunPlan(
            GamePlan.resolve(
                rule, key, mode, positions,
                findStrategy = { id -> entries.singleOrNull { it.key == id } },
                supports = { strategy, mode -> mode in strategy.runModes },
            )
        )
    }
}
