package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.runtime.Observation
import club.xiaojiawei.hs.runtime.ActionConfirmationState
import club.xiaojiawei.hs.runtime.ConcedeSubmission
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.automation.retryEndTurn
import club.xiaojiawei.hs.automation.ActionOptions
import club.xiaojiawei.hs.automation.GameActionPlan
import club.xiaojiawei.hs.automation.ActionReadiness
import club.xiaojiawei.hs.automation.ActionReadiness.validateHandSource
import club.xiaojiawei.hs.automation.ActionControls
import club.xiaojiawei.hs.automation.ActionInputProgress
import club.xiaojiawei.hs.automation.ActionSources
import club.xiaojiawei.hs.automation.MinionInputInterrupted
import club.xiaojiawei.hs.automation.MulliganInput
import club.xiaojiawei.hs.automation.ActionTargetChecks
import club.xiaojiawei.hs.automation.selectionStillCurrent
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionOptions
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.sdk.ReadinessEnum
import club.xiaojiawei.hs.automation.TargetEvidence
import club.xiaojiawei.hs.common.geometry.DetectionArea
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong

/**
 * 单个物理输入通道，通过可注入端口使测试独立于原生输入。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DesktopActionExecutor(
    private val input: DesktopInput,
    private val beforeFirstInput: (DispatchContext) -> VisualConfirmation? = { null },
    private val afterLastInput: (DispatchContext, Int?) -> Unit = { _, _ -> },
    private val afterFailure: (DispatchContext) -> Unit = {},
    private val defaultInteraction: (ConfirmationOperationEnum) -> InteractionOptions = {
        InteractionOptions(InputReadinessPolicyEnum.IGNORE, false, Duration.ofSeconds(2), Duration.ofSeconds(2))
    },
    private val interactionChecks: DesktopInteractionChecks = DesktopInteractionChecks { _, _ ->
        throw ConfirmationRejected("宿主未提供交互视觉检查")
    },
    private val concedeMenu: () -> ConcedeMenuCheck = { OpenCvConcedeMenuCheck() },
    private val startLogTracking: (DispatchContext) -> Unit = {},
    private val choiceVisual: VisualConfirmationFactory = OpenCvVisualConfirmations(),
    private val whileEndTurnPending: (DispatchContext, (ActionConfirmationState) -> Unit) -> Boolean = { _, _ -> false },
    private val retryConcede: Boolean = true,
) : GameExecutionPlatform.Executor {
    private val queue =
        Executors.newSingleThreadExecutor { task -> Thread(task, "strategy-input").apply { isDaemon = true } }

    override val mulliganInput = MulliganInput()
    private val selectionEpoch = AtomicLong()
    private var pendingSelection: PendingSelection? = null

    private data class PendingSelection(
        val dispatch: DispatchContext,
        val before: Observation,
        val epoch: Long,
        val window: Long,
    ) {
        fun owns(current: Observation, geometry: ClientGeometry, inputEpoch: Long): Boolean {
            return epoch == inputEpoch && window == geometry.handle && selectionStillCurrent(dispatch, before, current)
        }
    }

    override fun invalidateSelection() {
        selectionEpoch.incrementAndGet()
    }

    @Volatile
    private var inputProgress: ActionInputProgress? = null

    override fun timeoutResult(context: DispatchContext): ActionResult? {
        val progress = inputProgress?.takeIf { it.actionId == context.actionId() }
        return ActionInputProgress.timeoutResult(context.actionId(), progress, input.responseAvailable)
    }

    override fun executionTimeout(context: DecisionContext, action: Decision.Action): Duration? {
        if (retryConcede && action.action is GameAction.Concede) return ConcedeSubmission.timeout
        val timeout = super.executionTimeout(context, action) ?: return null
        val options = interactionOptions(action.action, context.snapshot, context.playerId, action.interaction)
        val allowance = ActionOptions.inputAllowance(action.action, options) {
            defaultInteraction(ConfirmationOperationEnum.CHOOSE_ONE_READY)
        }
        return timeout.plus(allowance)
    }

    private fun interactionOptions(
        action: GameAction,
        snapshot: GameSnapshot,
        playerId: Int,
        explicit: InteractionOptions?
    ): InteractionOptions {
        val operation = ConfirmationOperationEnum.of(action, snapshot, playerId)
        return ActionOptions.executionInteraction(operation, explicit, defaultInteraction(operation))
    }

    override fun execute(dispatch: DispatchContext): CompletionStage<ActionResult> {
        val epoch = selectionEpoch.get()
        return CompletableFuture.supplyAsync({
            val progress = ActionInputProgress(dispatch).also { inputProgress = it }
            val sequence = progress.sequence
            val selection = progress.selection
            fun checkInputEpoch() {
                if (epoch != selectionEpoch.get()) throw ConfirmationRejected("输入所属工作轮次已结束")
            }

            fun submitted() {
                sequence.reportSubmitted()
                afterLastInput(dispatch, sequence.confirmationTargetCount)
            }
            try {
                dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                input.awaitResponse {
                    dispatch.decisionContext().cancellation.throwIfCancelled()
                    dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                }
                val responseGeneration = input.responseGeneration
                val action = dispatch.action()
                var beforeInput = dispatch.latestObservation()
                val initial = beforeInput.snapshot
                val playerId = dispatch.decisionContext().playerId
                val options = interactionOptions(action, initial, playerId, dispatch.interaction)
                val policy = options.sourceReadiness ?: throw ConfirmationRejected("缺少来源就绪策略")
                val targets = ActionTargetChecks(dispatch, sequence, options.checkTarget)
                val checkIdentity = options.checkIdentity == true
                val sourceId = ActionSources.key(action)?.entityId
                if (policy != InputReadinessPolicyEnum.IGNORE && sourceId == null && action !is GameAction.EndTurn)
                    throw ConfirmationRejected("此动作不支持来源就绪检查")
                if (targets.required && !input.supportsSelectionCancellation)
                    throw ConfirmationRejected("输入端口不支持取消目标选择")
                val checks = if (policy != InputReadinessPolicyEnum.IGNORE && action !is GameAction.EndTurn ||
                    checkIdentity || targets.required
                ) {
                    try {
                        interactionChecks.prepare(dispatch, options.copy(checkTarget = targets.required))
                    } catch (failure: IOException) {
                        throw ConfirmationRejected(failure.message.orEmpty(), failure)
                    } catch (failure: UnsupportedOperationException) {
                        throw ConfirmationRejected(failure.message.orEmpty(), failure)
                    }
                } else null
                val handChecks = checks != null && sourceId != null && initial.entities[sourceId]?.zone == ZoneEnum.HAND
                checks.use {
                    val resultVisual = beforeFirstInput(dispatch)
                    input.exclusive {
                        checkInputEpoch()
                        dispatch.decisionContext().cancellation.throwIfCancelled()
                        dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                        val geometry = input.geometry() ?: throw IllegalStateException("游戏窗口不可交互")
                        pendingSelection?.let { previous ->
                            pendingSelection = null
                            if (previous.owns(dispatch.latestObservation(), geometry, epoch)) {
                                input.recoverSelection(geometry) {
                                    checkInputEpoch()
                                    dispatch.decisionContext().cancellation.throwIfCancelled()
                                    val current = dispatch.latestObservation()
                                    dispatch.validateBeforeSend(current).ifPresent { throw ConfirmationRejected(it) }
                                    if (!previous.owns(current, geometry, epoch) || input.geometry() != geometry) {
                                        throw ConfirmationRejected("中断的选择已失效")
                                    }
                                }
                                throw ConfirmationRejected("已取消中断的选择，需按当前画面重新决策")
                            }
                        }
                        if (action is GameAction.EndTurn && policy != InputReadinessPolicyEnum.IGNORE) {
                            input.awaitEndTurnReady(
                                policy, options.readinessTimeout ?: throw ConfirmationRejected("缺少按钮就绪等待上限"),
                                clearPointer = {
                                    input.move(geometry, DesktopActionLayout.visualPointer(geometry))
                                }
                            ) {
                                dispatch.decisionContext().cancellation.throwIfCancelled()
                                dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                                if (input.geometry() != geometry)
                                    throw ConfirmationRejected("等待结束回合按钮期间游戏窗口已改变")
                            }
                        }
                        if (action is GameAction.Mulligan) {
                            submitMulligan(
                                action, initial, playerId, geometry, dispatch,
                                checkHost = {
                                    progress.checkRunning()
                                    dispatch.decisionContext().cancellation.throwIfCancelled()
                                    checkInputEpoch()
                                    input.checkMulliganResponse(responseGeneration)
                                    if (input.geometry() != geometry)
                                        throw ConfirmationRejected("换牌期间游戏窗口已改变")
                                },
                                checkAllowed = { initialInput -> sequence.requireAllowed(initialInput) },
                                beforeSubmit = {
                                    startLogTracking(dispatch)
                                    progress.begin()
                                },
                            )
                            submitted()
                            return@exclusive
                        }
                        if (action is GameAction.Concede) {
                            ConcedeMenuFlow.submit(
                                input, geometry, concedeMenu,
                                checkAllowed = {
                                    checkInputEpoch()
                                    if (!input.responseAvailable || input.responseGeneration != responseGeneration)
                                        throw GameResponseUnavailable("投降期间游戏响应状态已改变")
                                    dispatch.decisionContext().cancellation.throwIfCancelled()
                                    dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                                },
                                beforeSubmit = {
                                    startLogTracking(dispatch)
                                    dispatch.claimSurrender()
                                    progress.begin()
                                },
                                retry = retryConcede && !dispatch.hostSurrender,
                                ended = { ConcedeSubmission.ended(dispatch) },
                                onSubmitted = sequence::reportSubmitted,
                            )
                            afterLastInput(dispatch, sequence.confirmationTargetCount)
                            return@exclusive
                        }
                        var plan = layoutBeforeInput(dispatch, geometry)
                        val branch =
                            (action as? GameAction.PlayCard)?.let { ActionSlots.chooseOneSlot(it, initial, playerId) }
                        val drag = GameActionPlan.requiresDrag(action, initial, playerId)
                        var pointerPosition: Pixel? = null
                        var handSelected = false
                        try {
                            sequence.runSteps(
                                stepCount = { plan.size },
                                awaitTargetRelease = { step ->
                                    awaitTarget(
                                        dispatch,
                                        targets,
                                        checkNotNull(checks),
                                        geometry,
                                        beforeInput,
                                        checkNotNull(sourceId),
                                        checkNotNull(step.targetId),
                                        checkNotNull(options.targetTimeout),
                                        awaitingRelease = true,
                                        sourcePoint = { pointerPosition },
                                        onPointerMoved = { pointerPosition = it },
                                    )
                                },
                                afterStep = { step ->
                                    if (step.index == 1) targets.placed(beforeInput)
                                        ?.let { checkNotNull(checks).placed(it) }
                                },
                            ) { step ->
                                val index = step.index
                                if (!input.responseAvailable || input.responseGeneration != responseGeneration)
                                    throw GameResponseUnavailable("游戏响应状态已改变，停止本次交互")
                                val stepTargetId = step.targetId
                                val targetStep = stepTargetId != null
                                if (targetStep && action is GameAction.UsePower && action.abilityEntityId != null)
                                    input.afterAbilitySelection(options.abilitySelectionDelay!!)
                                else if (index > 0) input.betweenClicks(ActionControls.betweenInputsMillis(action, index))
                                targets.checkPlacement()
                                sequence.requireAllowed(initial = index == 0)
                                if (input.geometry() != geometry) throw ConfirmationRejected("输入过程中游戏窗口位置或大小已改变")
                                if (branch != null && index == plan.lastIndex - sequence.targetCount) {
                                    awaitChoiceReady(branch) {
                                        sequence.requireAllowed(initial = false)
                                        if (!input.responseAvailable || input.responseGeneration != responseGeneration)
                                            throw GameResponseUnavailable("等待抉择期间游戏响应状态已改变")
                                        if (input.geometry() != geometry) throw ConfirmationRejected("等待抉择期间游戏窗口已改变")
                                    }
                                }
                                if (index == 0 && checks != null) {
                                    val sourcePointer = VisualCheckPointer(geometry) {
                                        if (handChecks) validateHandSource(dispatch, initial, checkNotNull(sourceId))
                                    }
                                    if (policy != InputReadinessPolicyEnum.IGNORE) {
                                        val waiting = policy == InputReadinessPolicyEnum.WAIT_UNTIL_READY ||
                                                policy == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE
                                        val deadline = if (waiting) System.nanoTime() +
                                                (options.readinessTimeout
                                                    ?: throw ConfirmationRejected("缺少来源就绪等待上限")).toNanos() else 0L
                                        awaitSource(
                                            dispatch, checks, policy, deadline, geometry,
                                            if (handChecks) sourceId else null, initial, sourcePointer
                                        )
                                    }
                                    if (checkIdentity) {
                                        val snapshot = dispatch.latestObservation().snapshot
                                        ActionSources.requireIdentity(snapshot, checkNotNull(sourceId)) {
                                            checks.identity(snapshot) { handChecks && sourcePointer.clear() }
                                        }
                                    }
                                    if (!handChecks || policy != InputReadinessPolicyEnum.IGNORE || checkIdentity)
                                        checks.prepareBaseline(dispatch.latestObservation().snapshot)
                                }
                                fun stepInput(): ProjectedInput {
                                    if (index == 0) return layoutBeforeInput(dispatch, geometry).first()
                                    val current = dispatch.latestObservation().snapshot
                                    val player = dispatch.decisionContext().playerId
                                    if (stepTargetId != null) return DesktopActionLayout.inputTarget(
                                        action, current, player, stepTargetId, beforeInput.snapshot, geometry,
                                    )
                                    val currentPlan = DesktopActionLayout.inputPlan(action, current, player, geometry)
                                    if (currentPlan.size != plan.size) throw ConfirmationRejected("当前动作的输入步骤已变化")
                                    return currentPlan[index]
                                }

                                var projected = stepInput()
                                val dragTo = if (drag) plan[1].sampleDrag(geometry.width, geometry.height) else null
                                fun moveToTarget(via: List<PixelPoint> = emptyList()): ProjectedInput {
                                    val target = if (drag) projected.sampleDrag(geometry.width, geometry.height)
                                    else projected.sampleClick(geometry.width, geometry.height)
                                    if (via.isEmpty()) input.move(geometry, target, dragTo)
                                    else input.movePath(geometry, via, target, constrained = false) {
                                        dispatch.decisionContext().cancellation.throwIfCancelled()
                                    }
                                    input.beforeClick()
                                    return target
                                }

                                val target = if (targetStep && targets.required) {
                                    checkNotNull(checks)
                                    if (step.targetIndex > 0) checks.nextTarget(
                                        checkNotNull(stepTargetId), dispatch.latestObservation().snapshot
                                    )
                                    val checkedSnapshot = awaitTarget(
                                        dispatch, targets, checks, geometry, beforeInput,
                                        checkNotNull(sourceId), checkNotNull(stepTargetId),
                                        options.targetTimeout ?: throw ConfirmationRejected("缺少目标检查等待上限"),
                                        fromHand = handSelected,
                                        sourcePoint = { pointerPosition }, onPointerMoved = { pointerPosition = it },
                                    )
                                    handSelected = false
                                    projected = DesktopActionLayout.inputTarget(
                                        action, checkedSnapshot, dispatch.decisionContext().playerId,
                                        checkNotNull(stepTargetId), beforeInput.snapshot, geometry,
                                    )
                                    moveToTarget()
                                } else if (index == 0 && handChecks) {
                                    dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                                    validateHandSource(dispatch, initial, checkNotNull(sourceId))
                                    if (input.geometry() != geometry) throw ConfirmationRejected("移入前游戏窗口位置或大小已改变")
                                    val moved = moveToTarget()
                                    dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                                    validateHandSource(dispatch, initial, checkNotNull(sourceId))
                                    if (input.geometry() != geometry) throw ConfirmationRejected("点击前游戏窗口位置或大小已改变")
                                    moved
                                } else {
                                    val via =
                                        if (index == 1 && handSelected && GameActionPlan.requiresHandPlayLift(action)) {
                                            val source = checkNotNull(pointerPosition)
                                            GameActionPlan.handPlayPath(
                                                PixelPoint(source.x, source.y), projected.point,
                                                DesktopActionLayout.boardCenterY(geometry),
                                            ).dropLast(1)
                                        } else emptyList()
                                    moveToTarget(via)
                                }
                                fun stillValid(current: ProjectedInput) =
                                    current.point == projected.point && current.accepts(target.point)

                                if (index == 0) {
                                    beforeInput = dispatch.latestObservation()
                                    plan = layoutBeforeInput(dispatch, geometry, beforeInput)
                                    if (!stillValid(plan.first())) return@runSteps 0
                                    if (dragTo != null && !plan[1].accepts(dragTo.point)) return@runSteps 0
                                }
                                dispatch.decisionContext().cancellation.throwIfCancelled()
                                targets.checkPlacement()
                                if (index > 0) dispatch.validateInteractionContinuation()
                                    .ifPresent { throw ConfirmationRejected(it) }
                                if (input.geometry() != geometry) throw ConfirmationRejected("点击前游戏窗口位置或大小已改变")
                                if (index == 0) startLogTracking(dispatch)
                                if (drag) {
                                    checkInputEpoch()
                                    progress.begin()
                                    input.drag(geometry, target, checkNotNull(dragTo)) {
                                        checkInputEpoch()
                                        if (!input.responseAvailable || input.responseGeneration != responseGeneration)
                                            throw GameResponseUnavailable("拖动期间游戏响应状态已改变")
                                        dispatch.decisionContext().cancellation.throwIfCancelled()
                                        dispatch.validateInteractionContinuation()
                                            .ifPresent { throw ConfirmationRejected(it) }
                                    }
                                    return@runSteps plan.size - index
                                }
                                if (index > 0 && !stillValid(stepInput())) return@runSteps 0
                                if (!input.responseAvailable || input.responseGeneration != responseGeneration)
                                    throw GameResponseUnavailable("点击前游戏响应状态已改变")
                                dispatch.validateInteractionContinuation().ifPresent { throw ConfirmationRejected(it) }
                                checkInputEpoch()
                                progress.begin()
                                selection.beforeSend(sourceId != null && index < plan.lastIndex)
                                if (action is GameAction.SendEmote && index == 0) input.rightClick(geometry, target)
                                else {
                                    input.click(geometry, target)
                                }
                                pointerPosition = target.pixel
                                handSelected = index == 0 && action is GameAction.PlayCard
                                1
                            }
                        } catch (failure: Throwable) {
                            if (!dispatch.latestObservation().scopeActive) throw failure
                            if (failure is GameResponseUnavailable ||
                                failure is ConfirmationRejected && failure.cause == null && !input.responseAvailable
                            ) {
                                if (selection.canCancel() && epoch == selectionEpoch.get()) {
                                    pendingSelection = PendingSelection(dispatch, beforeInput, epoch, geometry.handle)
                                }
                                throw GameResponseUnavailable(failure.message ?: "游戏响应中断")
                            }
                            if (selection.pending) targets.checkPlacement()
                            try {
                                selection.cancel(
                                    stillCurrent = {
                                        epoch == selectionEpoch.get() && input.geometry() == geometry &&
                                                input.responseAvailable && input.responseGeneration == responseGeneration &&
                                                selectionStillCurrent(dispatch, beforeInput)
                                    },
                                ) { input.cancelSelection(geometry) }
                            } catch (recovery: Throwable) {
                                log.warn(recovery, actionLogMarker) { "取消选择输入失败：actionId=${dispatch.actionId()}" }
                            }
                            throw failure
                        }
                        if (action is GameAction.EndTurn && epoch == selectionEpoch.get() &&
                            dispatch.validateInteractionContinuation().isEmpty &&
                            resultVisual?.hasResultFrame() == true && input.geometry() == geometry
                        ) {
                            input.move(geometry, DesktopActionLayout.visualPointer(geometry))
                        }
                        submitted()
                        if (action is GameAction.EndTurn) {
                            var button: ProjectedInput? = null
                            fun canClick() = epoch == selectionEpoch.get() && input.responseAvailable &&
                                    responseGeneration == input.responseGeneration && input.geometry() == geometry
                            retryEndTurn(
                                whilePending = { check -> whileEndTurnPending(dispatch, check) },
                                prepare = {
                                    button = if (canClick()) {
                                        plan.first().sampleClick(geometry.width, geometry.height).also {
                                            input.move(geometry, it)
                                            input.beforeClick()
                                        }
                                    } else null
                                },
                                afterAttempt = {
                                    if (button != null && resultVisual?.hasResultFrame() == true && canClick() &&
                                        dispatch.validateInteractionContinuation().isEmpty
                                    ) input.move(geometry, DesktopActionLayout.visualPointer(geometry))
                                    button = null
                                },
                            ) {
                                val target = button
                                if (target != null && canClick()) {
                                    input.click(geometry, target)
                                    log.debug(marker = actionLogMarker) { "结束回合重试点击已发送：actionId=${dispatch.actionId()}" }
                                    true
                                } else false
                            }
                        }
                    }
                }
                sequence.sentResult()
            } catch (unavailable: GameResponseUnavailable) {
                afterFailure(dispatch)
                progress.interrupted(unavailable.message.orEmpty())
            } catch (accepted: MinionInputInterrupted) {
                afterFailure(dispatch)
                accepted.result(dispatch.actionId())
            } catch (rejected: ConfirmationRejected) {
                afterFailure(dispatch)
                progress.rejected(rejected.message.orEmpty())
            } catch (failure: Throwable) {
                afterFailure(dispatch)
                progress.unexpected(failure)
            } finally {
                if (inputProgress === progress) inputProgress = null
            }
        }, queue).minimalCompletionStage()
    }

    private fun submitMulligan(
        action: GameAction.Mulligan,
        snapshot: GameSnapshot,
        playerId: Int,
        geometry: ClientGeometry,
        dispatch: DispatchContext,
        checkHost: () -> Unit,
        checkAllowed: (Boolean) -> Unit,
        beforeSubmit: () -> Unit,
    ) {
        val slots = ActionControls.mulligan(action, snapshot, playerId)
        val locator = DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)
        val projected = MulliganInput.projectedControls(locator, snapshot, slots)
        val regions = slots.map { checkNotNull(projected.getValue(it.entityId).hitBounds) }
        input.mulliganView(regions).use { view ->
            mulliganInput.submit(
                snapshot, playerId, slots,
                currentSnapshot = { dispatch.latestObservation().snapshot },
                checkHost = checkHost,
                checkAllowed = checkAllowed,
                nextFrame = view::nextFrame,
                screenVisible = { it.visible },
                beforeConfirm = beforeSubmit,
                send = click@{ entityId, _, beforeClick ->
                    val target = checkNotNull(projected.getValue(entityId).input)
                        .sampleClick(geometry.width, geometry.height)
                    input.move(geometry, target)
                    input.beforeClick()
                    if (view.nextFrame(null)?.visible != true || !beforeClick()) return@click false
                    input.click(geometry, target)
                    view.inputCompleted()
                    true
                },
            )
        }
    }

    private fun layoutBeforeInput(
        dispatch: DispatchContext,
        geometry: ClientGeometry,
        observation: Observation = dispatch.latestObservation()
    ): List<ProjectedInput> {
        val context = dispatch.decisionContext()
        dispatch.validateBeforeSend(observation).ifPresent { throw ConfirmationRejected(it) }
        return DesktopActionLayout.inputPlan(dispatch.action(), observation.snapshot, context.playerId, geometry)
    }

    private inner class VisualCheckPointer(
        private val geometry: ClientGeometry,
        private val beforeMove: () -> Unit = {}
    ) {
        private var moved = false
        var moveNanos = 0L
            private set

        fun clear(): Boolean {
            if (moved) return false
            beforeMove()
            val start = System.nanoTime()
            moveToDetectionArea(geometry)
            moveNanos = System.nanoTime() - start
            moved = true
            return true
        }
    }

    private fun moveToDetectionArea(geometry: ClientGeometry): Pixel {
        if (input.geometry() != geometry) throw ConfirmationRejected("视觉检查前游戏窗口位置或大小已改变")
        val point = DesktopActionLayout.visualPointer(geometry)
        input.move(geometry, point)
        return point.pixel
    }

    private fun awaitChoiceReady(branch: ActionSlots.SubOptionSlot, checkAllowed: () -> Unit) {
        val operation = ConfirmationOperationEnum.CHOOSE_ONE_READY
        val target = VisualTarget(
            operation, candidateCount = branch.count, parentBoardSlot = branch.parentBoardSlot, firstModel = branch.firstModel,
        )
        ActionOptions.awaitChooseOneReady(
            defaultInteraction(operation), checkAllowed,
            warn = { message -> log.warn(marker = actionLogMarker) { message } },
            prepare = { choiceVisual.prepare(target, checkAllowed) },
            sample = VisualConfirmation::current,
            close = VisualConfirmation::close,
        )
    }

    private fun awaitSource(
        dispatch: DispatchContext,
        checks: InteractionCheckSession,
        policy: InputReadinessPolicyEnum,
        deadline: Long,
        geometry: ClientGeometry,
        handSourceId: Int?,
        before: GameSnapshot,
        pointer: VisualCheckPointer,
    ) {
        ActionReadiness.awaitSource(
            dispatch, policy, expired = { System.nanoTime() >= deadline + pointer.moveNanos },
            sample = {
                if (input.geometry() != geometry) throw ConfirmationRejected("来源检查期间游戏窗口已改变")
                if (handSourceId != null) validateHandSource(dispatch, before, handSourceId)
                val snapshot = dispatch.latestObservation().snapshot
                val source = checks.source(snapshot, pointer::clear)
                when {
                    source.skipped -> null
                    source.mappingVersion == snapshot.version -> source.state
                    else -> source.state.copy(readiness = ReadinessEnum.UNKNOWN)
                }
            },
            warn = { message -> log.warn(marker = actionLogMarker) { message } },
        )
    }


    private fun awaitTarget(
        dispatch: DispatchContext, targets: ActionTargetChecks, checks: InteractionCheckSession,
        geometry: ClientGeometry, beforeInput: Observation,
        sourceId: Int, targetId: Int, timeout: Duration, awaitingRelease: Boolean = false, fromHand: Boolean = false,
        sourcePoint: () -> Pixel?, onPointerMoved: (Pixel) -> Unit,
    ): GameSnapshot {
        val evidence = TargetEvidence(dispatch.actionId(), sourceId, targetId, awaitingRelease)
        fun movePointer() {
            if (awaitingRelease) {
                onPointerMoved(moveToDetectionArea(geometry))
                return
            }
            if (input.geometry() != geometry) throw ConfirmationRejected("视觉检查前游戏窗口位置或大小已改变")
            val source = sourcePoint() ?: throw ConfirmationRejected("缺少视觉检测起点")
            val snapshot = dispatch.latestObservation().snapshot
            val target = DesktopActionLayout.targetHitBounds(
                dispatch.action(), snapshot, dispatch.decisionContext().playerId, targetId, beforeInput.snapshot, geometry,
            )
            val path = DetectionArea.path(
                DesktopActionLayout.detectionAreas(geometry), PixelRect(0, 0, geometry.width, geometry.height),
                PixelPoint(source.x, source.y), target,
                handLiftY = if (fromHand) DetectionArea.handLiftY(source.y, DesktopActionLayout.boardCenterY(geometry))
                else null,
            ) ?: throw ConfirmationRejected("无可用的检测待放区")
            val destination = path.last()
            input.movePath(geometry, path.dropLast(1), ProjectedInput(destination), constrained = true) {
                dispatch.decisionContext().cancellation.throwIfCancelled()
            }
            if (input.geometry() != geometry) throw ConfirmationRejected("视觉检查期间游戏窗口位置或大小已改变")
            onPointerMoved(Pixel(destination.x, destination.y))
        }

        if (fromHand) movePointer()
        return evidence.awaitChecked(
            targets, beforeInput, timeout,
            checkHost = {
                if (input.geometry() != geometry) throw ConfirmationRejected(
                    if (awaitingRelease) "等待指向阶段切换期间游戏窗口已改变" else "目标检查期间游戏窗口已改变"
                )
            },
            moveToDetectionArea = ::movePointer,
            alreadyMoved = fromHand,
        ) { snapshot, prepareFrame ->
            val result = checks.target(snapshot, prepareFrame)
            snapshot.takeIf { result?.skipped == true || evidence.accepts(result?.observation, snapshot.version) }
        }
    }

    override fun close() {
        // 已取消会话的任务通过取消信号结束。
        queue.shutdown()
    }

    /**
     * 等待已经排队的物理输入退出；会话取消或超时不代表原生调用已经返回。
     */
    override fun awaitIdle(): CompletionStage<Void> {
        val idle = CompletableFuture<Void>()
        try {
            queue.execute { idle.complete(null) }
        } catch (failure: RejectedExecutionException) {
            idle.completeExceptionally(failure)
        }
        return idle.minimalCompletionStage()
    }


}

/**
 * 桌面输入端口，由宿主实现并通过独占操作段执行物理输入。
 * @author 肖嘉威
 * @date 2026/10/24
 */
interface DesktopInput {
    val responseAvailable: Boolean get() = true
    val responseGeneration: Long get() = 0
    fun checkMulliganResponse(expectedGeneration: Long)
    fun pollResponse(): Boolean = responseAvailable
    fun awaitResponse(checkAllowed: () -> Unit) {
        checkAllowed()
    }

    fun closeResponseCheck() {}
    fun recoverSelection(geometry: ClientGeometry, checkAllowed: () -> Unit) {
        checkAllowed()
        cancelSelection(geometry)
    }

    /** 当前阶段进入后，客户端展示动画所需的时间；由具体输入宿主提供。 */
    fun presentationDelay(snapshot: GameSnapshot): Duration = Duration.ZERO
    fun mulliganView(regions: List<PixelRect>): DesktopMulliganView =
        throw ConfirmationRejected("宿主未提供起手换牌画面")

    fun geometry(): ClientGeometry?
    fun exclusive(action: () -> Unit)
    fun move(geometry: ClientGeometry, pixel: Pixel) {}
    fun move(geometry: ClientGeometry, target: ProjectedInput, dragTo: ProjectedInput? = null) {
        move(geometry, target.pixel)
    }

    fun movePath(
        geometry: ClientGeometry, via: List<PixelPoint>, target: ProjectedInput, constrained: Boolean,
        checkCancelled: () -> Unit,
    ) {
        for (point in via) {
            checkCancelled()
            move(geometry, Pixel(point.x, point.y))
        }
        checkCancelled()
        move(geometry, target)
    }

    fun beforeClick() {}

    /**
     * 等待结束回合按钮可用，等待期间持续检查动作许可。
     */
    fun awaitEndTurnReady(
        policy: InputReadinessPolicyEnum,
        timeout: Duration,
        clearPointer: () -> Unit,
        checkAllowed: () -> Unit
    ) {
        throw UnsupportedOperationException("输入端口没有实现结束回合按钮检查")
    }

    fun click(geometry: ClientGeometry, target: ProjectedInput)
    fun rightClick(geometry: ClientGeometry, target: ProjectedInput) {
        throw UnsupportedOperationException("输入端口没有实现右键")
    }

    /** 按下后移动再释放，避免把随从调位误解释为单击激活能力。 */
    fun drag(geometry: ClientGeometry, from: ProjectedInput, to: ProjectedInput, checkCancelled: () -> Unit) {
        throw UnsupportedOperationException("输入端口没有实现拖动")
    }

    val supportsSelectionCancellation: Boolean get() = false

    /**
     * 取消当前点选状态，不提交当前指向目标。
     */
    fun cancelSelection(geometry: ClientGeometry) {
        throw UnsupportedOperationException("输入端口没有实现取消选择")
    }

    fun betweenClicks(delayMillis: Long = ActionControls.BETWEEN_INPUTS_MILLIS)

    /**
     * 为选中的随从能力卡牌退出动画预留时间，再进行目标定位和点击。
     */
    fun afterAbilitySelection(delay: Duration) {
        Thread.sleep(delay)
    }
}

/**
 * 游戏窗口原点、大小及输入模式。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class ClientGeometry(
    val handle: Long,
    val width: Int,
    val height: Int,
    val screenX: Int,
    val screenY: Int,
    val inputMode: Int
)

/**
 * 游戏客户区坐标系中的像素位置。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class Pixel(val x: Int, val y: Int)
