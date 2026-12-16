package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 佣兵战纪
 * @author 肖嘉威
 * @date 2022/11/25 12:42
 */
object LettuceMapModeStrategy : ReturnToHubModeStrategy(DesktopPageEnum.LETTUCE_MAP) {
    override fun returnTarget(): DesktopPageEnum = returnTarget(UnifiedStrategyManager.effectivePlan().mode)

    internal fun returnTarget(mode: RunModeEnum): DesktopPageEnum =
        checkNotNull(RunModeNavigation.afterEntry(DesktopPageEnum.LETTUCE_MAP, mode))
}
