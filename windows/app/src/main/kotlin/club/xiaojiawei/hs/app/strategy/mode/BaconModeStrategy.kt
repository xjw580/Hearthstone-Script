package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.listener.log.GameLogCapacity
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.LobbyGameFlow
import club.xiaojiawei.hs.runtime.PageEntryPreparation
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 酒馆
 * @author 肖嘉威
 * @date 2022/11/25 12:43
 */
object BaconModeStrategy : ReturnToHubModeStrategy(DesktopPageEnum.BACON) {

    @Volatile
    private var entrance: ActionRequest? = null

    @Synchronized
    override fun wantEnter(task: AutomationTask) {
        if (entrance?.completion?.toCompletableFuture()?.isDone == false) return
        entrance = DesktopRequestService.enterFromHub(DesktopPageEnum.BACON, task)
    }

    @Synchronized
    override fun afterLeave() {
        entrance?.cancel()
        entrance = null
    }

    override fun beforeEnter(preparation: PageEntryPreparation) = DesktopLobbyPageEntry.prepare(preparation)

    override fun afterEnter(t: Any?, task: AutomationTask) {
        if (UnifiedStrategyManager.effectivePlan().mode == RunModeEnum.BACON) {
            if (!WorkRuleListener.canWork()) return
            val plan = UnifiedStrategyManager.prepareNextGame()
            val runMode = plan.mode
            if (runMode === RunModeEnum.BACON
            ) {
                if (runMode !in RunModeNavigation.supportedModes) {
                    throw AutomationBlockedException("${runMode.comment}未启用")
                }
                checkPage(task)
                if (matching(task) { match(plan, task) } == true) {
                    monitorMatching(plan, task)
                }
            } else {
                super.afterEnter(t, task)
            }
            return
        }
        super.afterEnter(t, task)
    }

    private fun clickStart(plan: StrategyRunPlan, task: AutomationTask): Boolean {
        checkLobby(plan, task)
        GameUtil.requirePageControls(listOf(PageControls.Battlegrounds.START), GamePageEnum.BACON)
        DesktopRequestService.startMatching(plan, task).awaitSuccess()
        return true
    }

    private fun checkLobby(plan: StrategyRunPlan, task: AutomationTask) {
        checkPage(task)
        WorkAccountCoordinator.checkMatching(plan)
    }

    private fun match(plan: StrategyRunPlan, task: AutomationTask): Boolean =
        LobbyGameFlow({ checkLobby(plan, task) }, GameLogCapacity::allowNextGame).match(
            canStartMatching = { DesktopRequestService.canStartMatching(true) { checkLobby(plan, task) } },
            ownsQueue = { WorkAccountCoordinator.ownsMatching(plan) },
            releaseQueue = { WorkAccountCoordinator.matchingEnded(plan) },
            submit = { clickStart(plan, task) },
        )

    /**
     * 等待进入对局，按酒馆匹配状态重试。
     */
    private fun monitorMatching(plan: StrategyRunPlan, task: AutomationTask) {
        if (!task.isCurrent()) return
        scheduleMatching(task) { match(plan, task) }
    }

}
