package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.runtime.*
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors

/**
 * 可取消并可等待执行结果的游戏请求。
 * @author 肖嘉威
 * @date 2026/11/28 22:58
 */
interface GameActionRequest {
    val actionId: String
    val completion: CompletionStage<ActionResult>
    val failureCause: Throwable? get() = null
    fun cancel(): Boolean
}

/**
 * 在同一输入通道中串行处理页面导航、匹配、错误恢复和表情请求。
 * @author 肖嘉威
 * @date 2026/11/28 22:58
 */
class GameRequestExecutor(
    private val screen: () -> PageNavigationScreen,
    private val navigator: GamePageNavigator,
    private val defaults: (ConfirmationOperationEnum) -> ConfirmationOptions,
    private val prepareVisual: (ConfirmationOperationEnum, EmoteEnum?, () -> Unit) -> VisualConfirmation,
    private val matchingErrorRecovery: MatchingErrorRecovery,
    private val sendMatching: (Boolean, () -> Unit) -> Unit,
    private val sendEmoteInput: (EmoteEnum, () -> Unit) -> Unit,
    private val checkAvailable: () -> Unit = {},
    private val gate: GameRequestGate = GameRequestGate(),
    private val onNavigation: (String, GameActionRequest) -> Unit = { _, _ -> },
    private val awaitResponse: (() -> Unit) -> Unit = { it() },
    private val matchingInterval: Duration = Duration.ofSeconds(1),
    private val onMatchingProgress: (MatchingProgressEnum) -> Unit = { LobbyInputLog.logger.info(it.message) },
) : AutoCloseable {
    private val lock = Any()
    private val pending = mutableSetOf<CompletableFuture<*>>()
    private var closed = false
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "game-request").apply { isDaemon = true }
    }

    private class AutomaticMatch(val lobby: PageNavigationScreen) {
        private val submittedAt = System.nanoTime()
        var confirmed = false

        fun awaitingConfirmation(): Boolean =
            !confirmed && System.nanoTime() - submittedAt < Duration.ofSeconds(5).toNanos()
    }

    private var automaticMatch: AutomaticMatch? = null

    fun navigate(
        target: GamePageEnum,
        confirmation: ConfirmationOptions? = null,
        source: GamePageEnum? = null,
        checkCurrent: () -> Unit = {},
    ): GameActionRequest =
        submit(target.operation, confirmation, checkCurrent, target.mode) { options, initial, inputStarted ->
            val current = screen()
            if (current.taskRevision != initial.taskRevision &&
                (current.current != target.mode || current.pending != null || current.revision - initial.revision != 1L)
            ) throw CancellationException("导航来源页面已改变")
            inputStarted()
            val expectedSource = source.takeUnless { current.current == target.mode && current.pending == null }
            navigator.navigate(actionId, target, options, check, expectedSource)
        }

    fun prepareEntering(
        state: PageNavigationScreen,
        confirmation: ConfirmationOptions? = null,
        checkCurrent: () -> Unit = {},
    ): GameActionRequest {
        val pages = GamePageEnum.entries.filter { it.mode == state.current }
        val operation = pages.firstOrNull()?.operation ?: return Request().apply {
            fail(ActionInputRejected("当前页面没有已实现的导航路径"), false)
        }
        return submit(operation, confirmation, checkCurrent, state.current) { options, _, inputStarted ->
            if (screen() != state) throw CancellationException("待准备的页面已改变")
            val currentOptions = if (confirmation == null) pages.associateWith { defaults(it.operation) } else null
            inputStarted()
            navigator.navigate(actionId, null, options, check, currentOptions = currentOptions)
        }
    }

    fun startMatching(
        battlegrounds: Boolean,
        confirmation: ConfirmationOptions? = null,
        checkCurrent: () -> Unit = {},
        input: ((() -> Unit) -> Unit)? = null,
    ): GameActionRequest = submitMatching(battlegrounds, confirmation, checkCurrent, input, automatic = false)

    private fun submitMatching(
        battlegrounds: Boolean,
        confirmation: ConfirmationOptions?,
        checkCurrent: () -> Unit,
        input: ((() -> Unit) -> Unit)?,
        automatic: Boolean,
    ): GameActionRequest =
        submit(matchingOperation(battlegrounds), confirmation, checkCurrent) { options, initial, inputStarted ->
            val required = if (input != null && !battlegrounds && initial.current == GamePageEnum.FRIENDLY.mode)
                GamePageEnum.FRIENDLY.mode else matchingPage(battlegrounds)
            checkScreen(initial, required)
            val operation = matchingOperation(battlegrounds)
            fun checkLobby() {
                check()
                if (screen() != initial) throw CancellationException("操作所属界面已改变")
            }

            fun start() {
                checkLobby()
                inputStarted()
                if (input == null) sendMatching(battlegrounds, ::checkLobby) else input(::checkLobby)
                if (automatic && required != GamePageEnum.FRIENDLY.mode) automaticMatch = AutomaticMatch(initial)
            }

            val visual = if (options.visual == true) prepareVisual(operation, null, ::checkLobby) else null
            visual.use {
                if (!battlegrounds && visual != null) {
                    startTraditionalMatch(actionId, options, visual, ::checkLobby, ::start)
                } else {
                    start()
                    confirmInput(actionId, options, visual, ::checkLobby)
                }
            }
        }

    fun startAutomaticMatching(
        battlegrounds: Boolean,
        checkCurrent: () -> Unit,
        input: ((() -> Unit) -> Unit)? = null,
    ): GameActionRequest {
        LobbyInputLog.logger.info(if (battlegrounds) "点击酒馆开始按钮" else "点击传统对战开始按钮")
        return submitMatching(
            battlegrounds, ConfirmationOptions(log = false, visual = false), checkCurrent, input, automatic = true,
        )
    }

    fun sendEmote(
        emote: EmoteEnum,
        confirmation: ConfirmationOptions? = null,
        checkCurrent: () -> Unit = {},
    ): GameActionRequest = submit(
        ConfirmationOperationEnum.forEmote(emote),
        confirmation,
        checkCurrent
    ) { options, initial, inputStarted ->
        checkScreen(initial, "GAMEPLAY")
        fun checkGameplay() {
            check()
            if (screen() != initial) throw CancellationException("操作所属界面已改变")
        }

        val visual = if (options.visual == true)
            prepareVisual(ConfirmationOperationEnum.forEmote(emote), emote, ::checkGameplay) else null
        visual.use {
            checkGameplay()
            inputStarted()
            sendEmoteInput(emote, ::checkGameplay)
            confirmInput(actionId, options, visual, ::checkGameplay)
        }
    }

    fun canStartMatching(
        battlegrounds: Boolean,
        checkCurrent: () -> Unit,
        templateVisible: (templateId: String, checkCurrent: () -> Unit) -> Boolean,
    ): CompletionStage<Boolean> {
        val result = CompletableFuture<Boolean>()
        val revision = gate.revision
        if (gate.recovering) return CompletableFuture.completedFuture(false)
        val initial = screen()
        schedule(result) {
            fun checkLobby() {
                gate.checkAvailable(revision)
                if (result.isCancelled) throw CancellationException("匹配检查已取消")
                checkCurrent()
                checkAvailable()
                if (initial.current != matchingPage(battlegrounds) || initial.pending != null || screen() != initial)
                    throw CancellationException("已离开匹配界面")
            }

            val ready = gate.acquire(::checkLobby).use {
                checkLobby()
                val matching = if (battlegrounds) LobbyMatching.BATTLEGROUNDS else LobbyMatching.TOURNAMENT
                if (automaticMatch?.lobby != initial) automaticMatch = null
                val attempt = automaticMatch
                if (templateVisible(matching.templateId, ::checkLobby)) {
                    attempt?.confirmed = true
                    return@use false
                }
                checkLobby()
                if (matchingErrorRecovery.open(::checkLobby).use { it.dismissIfPresent() }) {
                    automaticMatch = null
                    return@use false
                }
                if (attempt != null) {
                    if (attempt.awaitingConfirmation()) return@use false
                    val lobbyReady = if (battlegrounds) {
                        templateVisible(GamePageEnum.BACON.operation.settingsId, ::checkLobby)
                    } else {
                        templateVisible(TournamentLobbyPreparation.START_READY_TEMPLATE, ::checkLobby) ||
                                templateVisible(GamePageEnum.TOURNAMENT.operation.settingsId, ::checkLobby)
                    }
                    if (!lobbyReady || templateVisible(matching.templateId, ::checkLobby)) return@use false
                    checkLobby()
                    automaticMatch = null
                    return@use true
                }
                val lobby = GamePageEnum.BACON
                if (!battlegrounds || defaults(lobby.operation).visual != true) return@use true
                navigator.navigate(
                    UUID.randomUUID().toString(), lobby, ConfirmationOptions(log = false, visual = true),
                    ::checkLobby, expectedSource = lobby,
                )
                !templateVisible(matching.templateId, ::checkLobby)
            }
            checkLobby()
            result.complete(ready)
        }
        return result.whenComplete { _, failure ->
            if (failure is GameResponseUnavailable)
                LobbyInputLog.logger.warn("跳过匹配状态检查：{}", failure.message)
        }
    }

    private class Request : GameActionRequest {
        override val actionId = UUID.randomUUID().toString()

        @Volatile
        override var failureCause: Throwable? = null
        val result = CompletableFuture<ActionResult>()
        override val completion: CompletionStage<ActionResult> get() = result.thenApply { it }
        override fun cancel(): Boolean = result.cancel(false)

        fun fail(failure: Exception, inputStarted: Boolean) {
            if (failure is InterruptedException || failure is CancellationException && failure !is GameResponseUnavailable) {
                if (failure is InterruptedException) Thread.currentThread().interrupt()
                result.completeExceptionally(failure)
                return
            }
            failureCause = failure
            val detail = failure.message ?: failure.javaClass.simpleName
            val status = if (inputStarted) ActionResult.StatusEnum.UNKNOWN else ActionResult.StatusEnum.REJECTED
            LobbyInputLog.logger.warn("游戏请求失败：actionId={}，status={}，原因={}", actionId, status, detail)
            result.complete(ActionResult(actionId, status, detail))
        }
    }

    private class Execution(val actionId: String, val check: () -> Unit)

    private fun submit(
        operation: ConfirmationOperationEnum,
        explicit: ConfirmationOptions?,
        checkCurrent: () -> Unit,
        navigationMode: String? = null,
        execute: Execution.(ConfirmationOptions, PageNavigationScreen, () -> Unit) -> ActionResult,
    ): GameActionRequest {
        val request = Request()
        val revision = gate.revision
        val initial = screen()
        val options = try {
            gate.checkAvailable(revision)
            val configured = operation.supported(defaults(operation))
            val requested = operation.supported(explicit ?: ConfirmationOptions())
            ActionOptions.inheritConfirmation(requested, configured)
        } catch (failure: Exception) {
            request.fail(failure, false)
            return request
        }
        operation.rejection(options)?.let {
            request.fail(ActionInputRejected(it), false)
            return request
        }
        schedule(request.result, onRegistered = { navigationMode?.let { onNavigation(it, request) } }) {
            var inputStarted = false
            fun checkCancelled() {
                gate.checkAvailable(revision)
                if (request.result.isCancelled) throw CancellationException("请求已取消")
                checkCurrent()
                checkAvailable()
            }
            try {
                checkCancelled()
                awaitResponse(::checkCancelled)
                val result = gate.acquire(::checkCancelled).use {
                    checkCancelled()
                    Execution(request.actionId, ::checkCancelled).execute(options, initial) { inputStarted = true }
                }
                checkCancelled()
                request.result.complete(result)
            } catch (failure: Exception) {
                request.fail(failure, inputStarted && failure !is ActionInputRejected)
            }
        }
        return request
    }

    private fun schedule(
        result: CompletableFuture<*>,
        onRegistered: () -> Unit = {},
        execute: () -> Unit,
    ) {
        synchronized(lock) {
            if (closed) {
                result.cancel(false)
                return
            }
            pending += result
        }
        try {
            if (!result.isCancelled) onRegistered()
            worker.execute {
                try {
                    if (!result.isCancelled) execute()
                } catch (failure: Throwable) {
                    result.completeExceptionally(failure)
                } finally {
                    synchronized(lock) { pending -= result }
                }
            }
        } catch (failure: Throwable) {
            synchronized(lock) { pending -= result }
            result.completeExceptionally(failure)
        }
    }

    private fun checkScreen(initial: PageNavigationScreen, required: String) {
        if (initial.current != required || initial.pending != null) throw ActionInputRejected("当前界面不支持此请求")
        if (screen() != initial) throw CancellationException("操作所属界面已改变")
    }

    private fun confirmInput(
        actionId: String,
        options: ConfirmationOptions,
        visual: VisualConfirmation?,
        checkCancelled: () -> Unit,
    ): ActionResult {
        visual?.inputCompleted(Instant.now())
        val flow = ConfirmationFlow(actionId, options, logFirst = false)
        flow.inputSent()
        while (true) {
            checkCancelled()
            if (flow.stage == ConfirmationFlow.StageEnum.VISUAL && checkNotNull(visual).poll()) flow.observeVisual()
            flow.result()?.let { return it }
            Thread.sleep(25)
        }
    }

    private fun startTraditionalMatch(
        actionId: String,
        options: ConfirmationOptions,
        visual: VisualConfirmation,
        checkCancelled: () -> Unit,
        start: () -> Unit,
    ): ActionResult {
        prepareMatchingErrorCheck { matchingErrorRecovery.open(checkCancelled) }.use { recovery ->
            recovery?.dismissIfPresent()
            while (true) {
                checkCancelled()
                onMatchingProgress(MatchingProgressEnum.SUBMITTING)
                start()
                visual.inputCompleted(Instant.now())
                val deadline = System.nanoTime() + matchingInterval.toNanos()
                while (System.nanoTime() < deadline) {
                    checkCancelled()
                    Thread.sleep(25)
                }
                checkCancelled()
                if (recovery?.dismissIfPresent() == true) {
                    onMatchingProgress(MatchingProgressEnum.ERROR_DISMISSED)
                    continue
                }
                var matching: Boolean? = null
                while (matching == null) {
                    checkCancelled()
                    matching = visual.current()
                    if (matching == null) Thread.sleep(25)
                }
                if (matching) {
                    checkCancelled()
                    onMatchingProgress(MatchingProgressEnum.MATCHING)
                    return checkNotNull(ConfirmationFlow(actionId, options, logFirst = false).apply {
                        inputSent()
                        observeVisual()
                    }.result())
                }
                onMatchingProgress(MatchingProgressEnum.NOT_MATCHING)
            }
        }
    }

    private fun prepareMatchingErrorCheck(prepare: () -> MatchingErrorCheck?): MatchingErrorCheck? = try {
        prepare()
    } catch (failure: Exception) {
        if (failure is CancellationException || failure is InterruptedException) throw failure
        LobbyInputLog.logger.warn("跳过匹配错误弹窗检查：{}", failure.message ?: failure.javaClass.simpleName)
        null
    }

    fun cancelAll() {
        val requests = synchronized(lock) { pending.toList() }
        requests.forEach { it.cancel(false) }
    }

    override fun close() {
        synchronized(lock) { closed = true }
        cancelAll()
        worker.shutdown()
    }

    enum class MatchingProgressEnum(val message: String) {
        SUBMITTING("点击开始按钮"),
        ERROR_DISMISSED("开始游戏错误弹窗已关闭，重新点击开始"),
        MATCHING("正在匹配中，等待进入对局"),
        NOT_MATCHING("未在匹配，重新点击开始")
    }

    private fun matchingPage(battlegrounds: Boolean) =
        if (battlegrounds) GamePageEnum.BACON.mode else GamePageEnum.TOURNAMENT.mode

    private fun matchingOperation(battlegrounds: Boolean) = if (battlegrounds)
        ConfirmationOperationEnum.START_MATCHING_BACON else ConfirmationOperationEnum.START_MATCHING
}

fun GameActionRequest.failure(result: ActionResult): Throwable? = when (result.status) {
    ActionResult.StatusEnum.CONFIRMED, ActionResult.StatusEnum.EXECUTED -> null
    else -> failureCause ?: ActionInputRejected(result.detail)
}
