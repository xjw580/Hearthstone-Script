package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.listener.log.GameLogCapacity
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.automation.LobbyGameFlow
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.runtime.PageEntryPreparation
import club.xiaojiawei.hs.runtime.TournamentLobbyPreparation
import club.xiaojiawei.hs.runtime.PageControlRef

/**
 * 传统对战
 * @author 肖嘉威
 * @date 2022/11/25 12:39
 */
object TournamentModeStrategy : AbstractModeStrategy<Any?>() {

    @Volatile
    private var entrance: ActionRequest? = null

    @Synchronized
    override fun wantEnter(task: AutomationTask) {
        if (entrance?.completion?.toCompletableFuture()?.isDone == false) return
        entrance = DesktopRequestService.enterFromHub(DesktopPageEnum.TOURNAMENT, task)
    }

    @Synchronized
    override fun afterLeave() {
        entrance?.cancel()
        entrance = null
    }

    override fun beforeEnter(preparation: PageEntryPreparation) = DesktopLobbyPageEntry.prepare(preparation)

    override fun afterEnter(t: Any?, task: AutomationTask) {
        if (WorkRuleListener.canWork()) {
            val plan = UnifiedStrategyManager.prepareNextGame()
            val runMode = plan.mode
            val source = DesktopPageEnum.TOURNAMENT
            val target = RunModeNavigation.afterEntry(source, runMode)
            if (target == null) {
                if (runMode !in RunModeNavigation.supportedModes) {
                    throw AutomationBlockedException("${runMode.comment}未启用")
                }
                checkPage(task)
                val selection = TournamentLobbyPreparation.Selection()
                if (matching(task) { match(plan, task, selection) } == true) {
                    monitorMatching(plan, task, selection)
                }
            } else {
                checkPage(task)
                task.workTask.watch(DesktopRequestService.returnTo(source, target, task))
            }
        }
    }

    fun selectDeck(plan: StrategyRunPlan, task: AutomationTask) {
        deckPreparation(plan, task).selectDeck { clickDeck(checkNotNull(plan.deckPosition), plan, task) }
    }

    internal fun clickDeck(position: Int, plan: StrategyRunPlan, task: AutomationTask) {
        LobbyGameFlow.clickDeck(position) { control ->
            clickDeckControl(control) { checkLobby(plan, task) }
        }
        SystemUtil.delayTiny()
    }

    private fun clickDeckControl(control: PageControlRef, checkCancelled: () -> Unit) =
        DesktopRequestGate.shared.acquire(checkCancelled).use {
            if (control in ModeNavigation.formatControls) DesktopLobbyObservation.clickFormat(control, checkCancelled)
            else GameUtil.leftPageButtonClick(control, checkCancelled)
        }

    private fun checkLobby(plan: StrategyRunPlan, task: AutomationTask) {
        checkPage(task)
        WorkAccountCoordinator.checkMatching(plan)
    }

    private fun deckPreparation(plan: StrategyRunPlan, task: AutomationTask) = TournamentLobbyPreparation(
        checkLobby = { checkLobby(plan, task) },
        matches = { id -> matches(ResultTemplateRef(id, "result-templates/json/actions/$id"), task) },
        tap = { control -> clickDeckControl(control) { checkLobby(plan, task) } },
        delayShort = SystemUtil::delayShort,
        delayMedium = SystemUtil::delayMedium,
        modeMatches = { id ->
            val template = ResultTemplateRef(id, "result-templates/json/actions/$id")
            ConfirmationTemplates.shared.configured("目标模式检查", id, template) != null && matches(template, task)
        },
    )

    private fun matches(template: ResultTemplateRef, task: AutomationTask): Boolean =
        DesktopLobbyObservation.matches(template) { checkPage(task) }

    fun startMatching(plan: StrategyRunPlan, task: AutomationTask) {
        clickStart(plan, task)
        monitorMatching(plan, task)
    }

    private fun clickStart(plan: StrategyRunPlan, task: AutomationTask) {
        checkLobby(plan, task)
        DesktopRequestService.startMatching(plan, task).awaitSuccess()
    }

    private fun match(
        plan: StrategyRunPlan,
        task: AutomationTask,
        selection: TournamentLobbyPreparation.Selection,
    ): Boolean {
        val flow = LobbyGameFlow({ checkLobby(plan, task) }, GameLogCapacity::allowNextGame)
        return flow.match(
            canStartMatching = { DesktopRequestService.canStartMatching(false) { checkLobby(plan, task) } },
            ownsQueue = { WorkAccountCoordinator.ownsMatching(plan) },
            releaseQueue = { WorkAccountCoordinator.matchingEnded(plan) },
            prepareLobby = {
                flow.prepareTournament(
                    plan.mode, checkNotNull(plan.deckPosition), deckPreparation(plan, task), selection,
                ) { clickDeck(it, plan, task) }
            },
            submit = {
                clickStart(plan, task)
                true
            },
        )
    }

    /**
     * 等待进入对局，按传统对战匹配状态重试。
     */
    private fun monitorMatching(
        plan: StrategyRunPlan,
        task: AutomationTask,
        selection: TournamentLobbyPreparation.Selection = TournamentLobbyPreparation.Selection(),
    ) {
        if (!task.isCurrent() || Mode.currMode != ModeEnum.TOURNAMENT) return
        scheduleMatching(task) { match(plan, task, selection) }
    }
}
