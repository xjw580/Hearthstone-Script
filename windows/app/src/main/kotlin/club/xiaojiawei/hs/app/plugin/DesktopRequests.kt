package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.automation.GameActionRequest
import club.xiaojiawei.hs.automation.GameRequestExecutor
import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.PageEntryPreparation
import club.xiaojiawei.hs.runtime.PageNavigationScreen
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionStage

/**
 * 可等待或取消的桌面操作请求
 * @author 肖嘉威
 * @date 2026/10/28 14:59
 */
interface ActionRequest : GameActionRequest {
    val rejectionReason: DesktopRequestRejectionEnum? get() = null
}

/**
 * 允许宿主按既定节奏重试的桌面请求拒绝原因
 * @author 肖嘉威
 * @date 2026/10/29 18:35
 */
enum class DesktopRequestRejectionEnum { MATCHING_ERROR_DISMISSED }

/**
 * 页面导航、匹配与表情请求
 * @author 肖嘉威
 * @date 2026/10/28 14:59
 */
interface DesktopRequests {
    fun enter(page: DesktopPageEnum, confirmation: ConfirmationOptions? = null): ActionRequest
    fun startMatchingBacon(confirmation: ConfirmationOptions? = null): ActionRequest
    fun enterTournament(confirmation: ConfirmationOptions? = null): ActionRequest
    fun startMatching(confirmation: ConfirmationOptions? = null): ActionRequest
    fun sendEmote(emote: EmoteEnum, confirmation: ConfirmationOptions? = null): ActionRequest
}

/**
 * 日志观测到的当前场景及切换目标
 * @author 肖嘉威
 * @date 2026/10/28 14:59
 */
data class RequestScreen(
    val current: ModeEnum?,
    val pending: ModeEnum?,
    val revision: Long = 0,
    val taskRevision: Long = revision,
) {
    internal fun shared() = PageNavigationScreen(current?.name, pending?.name, revision, taskRevision = taskRevision)
}

/**
 * 桌面请求的物理输入端口
 * @author 肖嘉威
 * @date 2026/10/28 14:59
 */
interface DesktopRequestInput {
    fun enterTournament()
    fun backToHub()
    fun startMatching()
    fun sendEmote(emote: EmoteEnum, checkCancelled: () -> Unit)
    fun startMatchingBacon(): Unit = throw UnsupportedOperationException("未提供酒馆战棋匹配输入")

    fun startMatching(battlegrounds: Boolean, checkCancelled: () -> Unit) {
        checkCancelled()
        if (battlegrounds) startMatchingBacon() else startMatching()
    }

    fun prepareNavigation(steps: List<PageNavigationStep>) {
        if (steps.any {
                !(it.source == DesktopPageEnum.HUB && it.destination == DesktopPageEnum.TOURNAMENT ||
                        it.source == DesktopPageEnum.GAME_MODE && it.destination == DesktopPageEnum.HUB)
            })
            throw ConfirmationRejected("未提供该路径的页面输入")
    }

    fun navigate(step: PageNavigationStep, checkCancelled: () -> Unit) {
        checkCancelled()
        when {
            step.source == DesktopPageEnum.HUB && step.destination == DesktopPageEnum.TOURNAMENT -> enterTournament()
            step.source == DesktopPageEnum.GAME_MODE && step.destination == DesktopPageEnum.HUB -> backToHub()
            else -> throw ConfirmationRejected("未提供该路径的页面输入")
        }
    }
}

/**
 * 将桌面输入、配置和任务交给共享请求执行器。
 * @author 肖嘉威
 * @date 2026/10/28 14:59
 */
class DesktopRequestExecutor(
    input: DesktopRequestInput,
    screen: () -> RequestScreen,
    defaults: (ConfirmationOperationEnum) -> ConfirmationOptions,
    visualConfirmations: VisualConfirmationFactory,
    checkAvailable: () -> Unit,
    gate: DesktopRequestGate = DesktopRequestGate(),
    retryInterval: Duration = Duration.ofMillis(1500),
    matchingErrorRecovery: MatchingErrorRecovery = MatchingErrorRecovery {
        throw UnsupportedOperationException("未提供传统匹配错误弹窗检查")
    },
    matchingInterval: Duration = Duration.ofSeconds(1),
    beforeEnter: (PageEntryPreparation) -> Unit = { it.awaitConfirmation() },
    performPageInput: (() -> Unit) -> Unit = { it() },
    onNavigation: (ModeEnum, ActionRequest) -> Unit = { _, _ -> },
    awaitResponse: (() -> Unit) -> Unit = { it() },
) : DesktopRequests, AutoCloseable {
    private val executor = GameRequestExecutor(
        screen = { screen().shared() },
        navigator = DesktopPageNavigator(
            input, screen, visualConfirmations, retryInterval, beforeEnter, performPageInput, defaults
        ).navigator,
        defaults = defaults,
        prepareVisual = { operation, emote, check ->
            visualConfirmations.prepare(VisualTarget(operation, variant = emote?.name), check)
        },
        matchingErrorRecovery = matchingErrorRecovery,
        sendMatching = input::startMatching,
        sendEmoteInput = input::sendEmote,
        checkAvailable = checkAvailable,
        gate = gate,
        onNavigation = { mode, request -> onNavigation(ModeEnum.valueOf(mode), DesktopActionRequest(request)) },
        awaitResponse = awaitResponse,
        matchingInterval = matchingInterval,
    )

    fun canStartMatching(battlegrounds: Boolean, checkCurrent: () -> Unit): CompletionStage<Boolean> =
        executor.canStartMatching(battlegrounds, checkCurrent) { id, check ->
            DesktopLobbyObservation.matches(ResultTemplates.all.first { it.id == id }, check)
        }

    override fun enter(page: DesktopPageEnum, confirmation: ConfirmationOptions?): ActionRequest =
        DesktopActionRequest(executor.navigate(page.shared, confirmation))

    internal fun enterFromHub(page: DesktopPageEnum, origin: AutomationTask): ActionRequest? {
        if (!origin.isCurrent()) return null
        val work = origin.workTask
        return work.watch(
            DesktopActionRequest(executor.navigate(page.shared, source = GamePageEnum.HUB) {
                if (!work.isCurrent()) throw CancellationException("请求已取消")
            })
        )
    }

    internal fun enterFrom(
        source: DesktopPageEnum,
        page: DesktopPageEnum,
        confirmation: ConfirmationOptions? = null,
        task: AutomationTask? = null,
    ): ActionRequest {
        val work = task?.workTask
        val originCurrent = task?.isCurrent?.invoke() != false
        return DesktopActionRequest(executor.navigate(page.shared, confirmation, source.shared) {
            if (!originCurrent || work?.isCurrent?.invoke() == false) throw CancellationException("请求已取消")
        })
    }

    override fun enterTournament(confirmation: ConfirmationOptions?): ActionRequest =
        enter(DesktopPageEnum.TOURNAMENT, confirmation)

    internal fun prepareCurrent(state: RequestScreen, confirmation: ConfirmationOptions? = null): ActionRequest =
        DesktopActionRequest(executor.prepareEntering(state.shared(), confirmation))

    override fun startMatchingBacon(confirmation: ConfirmationOptions?): ActionRequest =
        DesktopActionRequest(executor.startMatching(true, confirmation))

    override fun startMatching(confirmation: ConfirmationOptions?): ActionRequest =
        DesktopActionRequest(executor.startMatching(false, confirmation))

    internal fun startMatching(
        task: AutomationTask,
        battlegrounds: Boolean,
        input: (() -> Unit) -> Unit
    ): ActionRequest =
        DesktopActionRequest(
            executor.startAutomaticMatching(
                battlegrounds,
                checkCurrent = { if (!task.isCurrent()) throw CancellationException("请求已取消") },
                input = input,
            )
        )

    override fun sendEmote(emote: EmoteEnum, confirmation: ConfirmationOptions?): ActionRequest =
        DesktopActionRequest(executor.sendEmote(emote, confirmation))

    fun cancelAll() = executor.cancelAll()

    override fun close() = executor.close()
}

internal class DesktopActionRequest(val request: GameActionRequest) : ActionRequest, GameActionRequest by request

internal fun ActionRequest.failure(result: ActionResult): Throwable? = when (result.status) {
    ActionResult.StatusEnum.CONFIRMED, ActionResult.StatusEnum.EXECUTED -> null
    else -> failureCause ?: IllegalStateException(result.detail)
}

internal fun ActionRequest.awaitSuccess(): ActionResult = completion.toCompletableFuture().join().also {
    failure(it)?.let { cause -> throw cause }
}
