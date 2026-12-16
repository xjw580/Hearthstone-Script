package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 乱斗
 * @author 肖嘉威
 * @date 2023/7/8 15:29
 */
object TavernBrawlModeStrategy : ReturnToHubModeStrategy(DesktopPageEnum.TAVERN_BRAWL) {
    override fun returnTarget(): DesktopPageEnum = returnTarget(UnifiedStrategyManager.effectivePlan().mode)

    internal fun returnTarget(mode: RunModeEnum): DesktopPageEnum =
        checkNotNull(RunModeNavigation.afterEntry(DesktopPageEnum.TAVERN_BRAWL, mode))
}
