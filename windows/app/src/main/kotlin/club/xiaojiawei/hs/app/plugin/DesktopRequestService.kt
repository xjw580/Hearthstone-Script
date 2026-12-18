package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.interfaces.closer.ScheduledCloser
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.listener.log.GameLogCapacity
import club.xiaojiawei.hs.app.listener.log.GameObservationService
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.LobbyInputLog
import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionStage

/**
 * 应用中的桌面操作请求入口
 * @author 肖嘉威
 * @date 2026/10/28 14:59
 */
object DesktopRequestService : ScheduledCloser {
    private val native = NativeDesktopInput()
    private val settings = ActionConfirmationSettings()
    private val entries = PageEntryCoordinator(Mode::requestScreen)
    private val executor = DesktopRequestExecutor(
        input = object : DesktopRequestInput {
            override fun enterTournament() {
                GameUtil.leftPageButtonClick(PageControls.Hub.CONSTRUCTED) {}
            }

            override fun backToHub() {
                GameUtil.leftPageButtonClick(PageControls.OtherModes.BACK) {}
            }

            override fun startMatching() = clickMatching(false, null)

            override fun startMatchingBacon() = clickMatching(true, null)

            override fun startMatching(battlegrounds: Boolean, checkCancelled: () -> Unit) =
                clickMatching(battlegrounds, null, checkCancelled)

            override fun prepareNavigation(steps: List<PageNavigationStep>) {
                steps.forEach { GameUtil.requirePageControls(it.controls, it.source.shared) }
            }

            override fun navigate(step: PageNavigationStep, checkCancelled: () -> Unit) {
                GameInputReadiness.shared.await(checkCancelled, timeout = null)
                native.exclusive {
                    step.controls.forEachIndexed { index, control ->
                        if (index > 0) native.betweenClicks()
                        checkCancelled()
                        GameInputReadiness.shared.requireReady(checkNotNull(native.geometry()).handle)
                        if (Mode.currMode != step.source.mode || Mode.nextMode != null)
                            throw CancellationException("控件所属页面已改变")
                        val point = GameUtil.leftPageButtonClick(control, checkCancelled)
                            ?: throw GameResponseUnavailable("页面控件未接收输入：${step.controls[index].id}")
                        LobbyInputLog.navigation(
                            step.source.shared, step.destination.shared, step.controls[index].id,
                            point.x, point.y, Mode.requestScreen().shared()
                        )
                    }
                }
            }

            override fun sendEmote(emote: EmoteEnum, checkCancelled: () -> Unit) {
                GameInputReadiness.shared.await(checkCancelled, timeout = null)
                val gameType = GameObservationService.latest?.result?.frame?.snapshot?.gameType
                native.exclusive {
                    checkCancelled()
                    val geometry = native.geometry() ?: throw IllegalStateException("游戏窗口不可交互")
                    val targets = DesktopActionLayout.emote(emote, geometry, gameType)
                    targets.forEachIndexed { index, control ->
                        if (index > 0) native.betweenClicks()
                        checkCancelled()
                        val target = control.sampleClick(geometry.width, geometry.height)
                        native.move(geometry, target)
                        native.beforeClick()
                        checkCancelled()
                        if (index == 0) native.rightClick(geometry, target) else native.click(geometry, target)
                    }
                }
            }
        },
        screen = Mode::requestScreen,
        defaults = { settings.resolve(it, null) },
        visualConfirmations = OpenCvVisualConfirmations(),
        checkAvailable = ::checkAvailable,
        awaitResponse = { check -> GameInputReadiness.shared.await(check, timeout = null) },
        gate = DesktopRequestGate.shared,
        beforeEnter = { preparation ->
            val strategy = ModeEnum.valueOf(preparation.page.mode).modeStrategy
            if (strategy == null) preparation.awaitConfirmation() else strategy.beforeEnter(preparation)
        },
        performPageInput = { action ->
            GameInputReadiness.shared.await(::checkAvailable, timeout = null)
            native.exclusive(action)
        },
        onNavigation = entries::track,
        matchingErrorRecovery = OpenCvMatchingErrorRecovery(clickConfirm = { button, width, height, check ->
            native.exclusive {
                GameUtil.leftPagePixelClick(button, width, height, check)
                    ?: throw GameResponseUnavailable("匹配错误弹窗未接收输入")
            }
        }),
    )

    val requests: DesktopRequests get() = executor

    internal fun enterFromHub(page: DesktopPageEnum, task: AutomationTask): ActionRequest? =
        executor.enterFromHub(page, task)

    internal fun startMatching(plan: StrategyRunPlan, task: AutomationTask): ActionRequest {
        val battlegrounds = plan.mode == RunModeEnum.BACON
        return executor.startMatching(task, battlegrounds) { check ->
            if (!GameLogCapacity.allowNextGame()) throw CancellationException("当前日志状态不允许开始新对局")
            clickMatching(battlegrounds, plan, check)
        }
    }

    private fun clickMatching(battlegrounds: Boolean, plan: StrategyRunPlan?, check: () -> Unit = {}) =
        WorkAccountCoordinator.matchingInput(plan) {
            GameInputReadiness.shared.requireReady(checkNotNull(native.geometry()).handle)
            check()
            val button =
                if (battlegrounds) PageControls.Battlegrounds.START else PageControls.Constructed.START
            val point = GameUtil.leftPageButtonClick(button, check)
                ?: throw GameResponseUnavailable("匹配按钮未接收输入：${button.id}")
            LobbyInputLog.matching(button.id, point.x, point.y, Mode.requestScreen().shared())
        }

    internal fun returnTo(
        source: DesktopPageEnum,
        target: DesktopPageEnum,
        task: AutomationTask? = null
    ): ActionRequest =
        executor.enterFrom(source, target, task = task)

    internal fun canStartMatching(battlegrounds: Boolean, checkCurrent: () -> Unit): Boolean =
        executor.canStartMatching(battlegrounds, checkCurrent).toCompletableFuture().join()

    fun prepareEntering(state: RequestScreen) = entries.prepare(state) {
        executor.prepareCurrent(state)
    }

    fun claimEntering(state: RequestScreen, ready: CompletionStage<Boolean>) = entries.claim(state, ready)

    init {
        TaskManager.addTask(this)
    }

    private fun checkAvailable() {
        if (!WorkRuleListener.working || WorkAccountCoordinator.transitioning)
            throw CancellationException("自动操作已暂停")
    }

    override fun stopAll() {
        executor.cancelAll()
        entries.clear()
        native.closeResponseCheck()
    }
}
