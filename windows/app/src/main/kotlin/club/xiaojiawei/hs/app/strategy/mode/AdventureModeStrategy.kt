package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.listener.log.GameLogCapacity
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.automation.LobbyGameFlow
import club.xiaojiawei.hs.automation.LobbyInputLog
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.PracticeLobbyPreparation
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * 冒险模式
 * @author 肖嘉威
 * @date 2022/11/25 12:41
 */
object AdventureModeStrategy : AbstractModeStrategy<Any?>() {

    private val practiceTemplates = listOf(
        ResultTemplates.ENTER_PRACTICE_OPPONENT,
        ResultTemplates.ENTER_PRACTICE_DECK,
        ResultTemplates.ENTER_ADVENTURE,
        ResultTemplates.ENTER_PRACTICE,
        ResultTemplates.NORMAL_PRACTICE_MODE,
        ResultTemplates.EXPERT_PRACTICE_MODE,
        ResultTemplates.PREVIOUS_DECK_PAGE_ARROW,
        ResultTemplates.PRACTICE_OPPONENT_NOT_READY,
    ).associateBy { it.id }

    override fun wantEnter(task: AutomationTask) {
        schedule(task) {
            EXTRA_THREAD_POOL.schedule(
                task.runnable { GameModeModeStrategy.wantEnter(task) },
                DELAY_TIME,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    override fun preparesOwnEntry() = UnifiedStrategyManager.effectivePlan().mode == RunModeEnum.PRACTICE

    override fun afterEnter(t: Any?, task: AutomationTask) {
        if (WorkRuleListener.canWork()) {
            val plan = UnifiedStrategyManager.prepareNextGame()
            val runMode = plan.mode
            val source = DesktopPageEnum.ADVENTURE
            val target = RunModeNavigation.afterEntry(source, runMode)
            if (target == null) {
                if (runMode !in RunModeNavigation.supportedModes) {
                    throw AutomationBlockedException("${runMode.comment}未启用")
                }
                fun checkLobby() {
                    checkPage(task)
                    WorkAccountCoordinator.checkMatching(plan)
                }
                LobbyGameFlow(::checkLobby, GameLogCapacity::allowNextGame).practice(
                    deckPosition = checkNotNull(plan.deckPosition),
                    preparation = { submit ->
                        PracticeLobbyPreparation(
                            checkLobby = ::checkLobby,
                            matches = ::matches,
                            tap = { control, checkStep ->
                                clickPage(control, checkCancelled = checkStep) != null
                            },
                            start = submit,
                            delayShort = SystemUtil::delayShort,
                            delayMedium = SystemUtil::delayMedium,
                            waitForPage = Thread::sleep,
                        )
                    },
                    selectDeck = { position, checkStep ->
                        LobbyGameFlow.clickDeck(position) { control ->
                            clickPage(control, checkCancelled = checkStep) != null
                        }.also { if (it) SystemUtil.delayTiny() }
                    },
                    advance = { checkStep ->
                        clickPage(PracticeLobbyPreparation.ADVANCE_CONTROL, checkCancelled = checkStep) != null
                    },
                    submit = { checkStep ->
                        DesktopRequestGate.shared.acquire(checkStep).use {
                            checkStep()
                            WorkAccountCoordinator.matchingInput(plan) {
                                LobbyInputLog.practiceStart()
                                val clicked = try {
                                    GameUtil.leftPageButtonClick(PracticeLobbyPreparation.START_CONTROL, checkStep)
                                } catch (failure: ActionInputRejected) {
                                    WorkAccountCoordinator.matchingEnded(plan)
                                    throw failure
                                }
                                if (clicked == null) {
                                    WorkAccountCoordinator.matchingEnded(plan)
                                    throw GameResponseUnavailable("练习模式开始按钮未接收输入")
                                }
                            }
                        }
                    },
                )
            } else {
                checkPage(task)
                task.workTask.watch(DesktopRequestService.returnTo(source, target, task))
            }
        }
    }

    private fun matches(ids: List<String>, timeout: Duration, checkLobby: () -> Unit): List<String> {
        val deadline = System.nanoTime() + timeout.toNanos()
        val candidates = ids.map(practiceTemplates::getValue)
        val templates = ConfirmationTemplates.shared
        candidates.forEach(templates::prepare)
        SharedGameFrames.shared.acquire(50).use { reader ->
            val frame = reader.awaitGameFrame(Instant.now(), {
                checkLobby()
                if (deadline - System.nanoTime() <= 0) throw GameResponseUnavailable("无法取得练习模式新画面")
            })
            return candidates.filter { templates.matches(it, frame) }.map { it.id }
        }
    }

}
