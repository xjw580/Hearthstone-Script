package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.listener.log.GameLogCapacity
import club.xiaojiawei.hs.app.plugin.StrategyRunPlan
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.automation.LobbyGameFlow
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * @author 肖嘉威 xjw580@qq.com
 * @date 2023/11/6 15:40
 */
object FriendlyModeStrategy : AbstractModeStrategy<Any?>() {

    override fun wantEnter(task: AutomationTask) {
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
        if (!WorkRuleListener.canWork()) return
        lateinit var prepared: StrategyRunPlan
        LobbyGameFlow({ checkPage(task) }, GameLogCapacity::allowNextGame).friendly(
            supportsFriendly = {
                val plan = runCatching { UnifiedStrategyManager.effectivePlan() }.getOrNull()
                plan?.strategy?.supports(RunModeEnum.FRIENDLY) == true
            },
            unsupported = { AutomationBlockedException(it) },
            selectDeck = {
                prepared = UnifiedStrategyManager.prepareNextGame()
                TournamentModeStrategy.selectDeck(prepared, task)
            },
            waitForSelection = SystemUtil::delayShort,
            submit = { TournamentModeStrategy.startMatching(prepared, task) },
        )
    }
}
