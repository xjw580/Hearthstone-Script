package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.automation.TurnReadiness
import club.xiaojiawei.hs.vision.capture.SharedFrames
import club.xiaojiawei.hs.runtime.ActionConfirmationState
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.runtime.SurrenderPolicy
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionKindEnum
import club.xiaojiawei.hs.sdk.InteractionOptions
import club.xiaojiawei.hs.sdk.PluginContext
import club.xiaojiawei.hs.sdk.StrategyFactory
import club.xiaojiawei.hs.sdk.VisualObservation
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 桌面输入与 OpenCV 视觉服务的执行平台适配。
 * @author 肖嘉威
 * @date 2026/11/7 13:55
 */
class DesktopGameExecution private constructor(
    private val input: DesktopInput,
    private val interactionVisual: InteractionVisualService,
    private val defaultInteraction: (ConfirmationOperationEnum) -> InteractionOptions,
    private val concedeMenu: () -> ConcedeMenuCheck,
    private val visualConfirmations: VisualConfirmationFactory,
    private val retryConcede: Boolean,
) : GameExecutionPlatform {
    private var turnFrames: SharedFrames.Lease? = null
    private var closed = false

    @Synchronized
    override fun readySource(request: TurnReadiness.Request): String? {
        if (closed) return null
        val reader = turnFrames ?: interactionVisual.frames.acquire(33).also { turnFrames = it }
        val frame = reader.latest() ?: return null
        fun current(): Boolean {
            val age = Duration.between(frame.capturedAt, Instant.now())
            return VisualEvidenceTracker.isFresh(age) && age.toNanos() <= System.nanoTime() - request.started &&
                    reader.isCurrent(frame)
        }
        if (!current()) return null
        return interactionVisual.detector.readySource(frame, request)?.takeIf { current() }
    }

    @Synchronized
    override fun stopTurnObservation() {
        turnFrames?.close()
        turnFrames = null
    }

    override fun inputReady(): Boolean = input.pollResponse()
    override fun presentationDelay(snapshot: GameSnapshot): Duration = input.presentationDelay(snapshot)

    override fun update(snapshot: GameSnapshot, playerId: Int?) = interactionVisual.update(snapshot, playerId)

    override fun watch(entityId: Int, kind: InteractionKindEnum): AutoCloseable = interactionVisual.watch(entityId, kind)

    override fun createExecutor(
        prepareInput: (DispatchContext) -> VisualConfirmation?,
        beforeInput: (DispatchContext) -> Unit,
        inputSent: (DispatchContext, Int?) -> Unit,
        inputFailed: (DispatchContext) -> Unit,
        whileEndTurnPending: (DispatchContext, (ActionConfirmationState) -> Unit) -> Boolean,
    ): GameExecutionPlatform.Executor = DesktopActionExecutor(
        input, prepareInput, inputSent, inputFailed,
        defaultInteraction, OpenCvInteractionChecks(interactionVisual), concedeMenu, beforeInput, visualConfirmations,
        whileEndTurnPending, retryConcede
    )

    @Synchronized
    override fun close() {
        closed = true
        stopTurnObservation()
        interactionVisual.close()
        input.closeResponseCheck()
    }

    companion object {
        fun create(
            factory: StrategyFactory,
            config: PluginContext,
            input: DesktopInput,
            clock: Clock = Clock.systemUTC(),
            defaultConfirmationTimeout: () -> Duration = { Duration.ofSeconds(3) },
            defaultConfirmation: (ConfirmationOperationEnum) -> ConfirmationOptions = {
                ConfirmationOptions(true, false)
            },
            visualConfirmations: VisualConfirmationFactory = VisualConfirmationFactory { _, _ ->
                throw UnsupportedOperationException("宿主未提供视觉确认")
            },
            requestGate: DesktopRequestGate = DesktopRequestGate(),
            defaultInteraction: (ConfirmationOperationEnum) -> InteractionOptions = {
                InteractionOptions(InputReadinessPolicyEnum.IGNORE, false, Duration.ofSeconds(2), Duration.ofSeconds(2))
            },
            operationConfirmationTimeout: ((ConfirmationOperationEnum) -> Duration)? = null,
            interactionVisualFactory: ((VisualObservation, Long) -> Unit) -> InteractionVisualService = { callback ->
                InteractionVisualService(callback)
            },
            concedeMenu: () -> ConcedeMenuCheck = { OpenCvConcedeMenuCheck() },
            surrender: SurrenderPolicy? = null,
        ): GameExecutionBridge = GameExecutionBridge(
            factory, config,
            platform = { callback ->
                DesktopGameExecution(
                    input,
                    interactionVisualFactory(callback),
                    defaultInteraction,
                    concedeMenu,
                    visualConfirmations,
                    retryConcede = factory.id() != GameDebugSession.FACTORY_ID,
                )
            },
            clock = clock,
            defaultConfirmationTimeout = defaultConfirmationTimeout,
            defaultConfirmation = defaultConfirmation,
            visualConfirmations = visualConfirmations,
            requestGate = requestGate,
            operationConfirmationTimeout = operationConfirmationTimeout,
            selectionReadiness = defaultInteraction,
            surrender = surrender,
        )
    }
}
