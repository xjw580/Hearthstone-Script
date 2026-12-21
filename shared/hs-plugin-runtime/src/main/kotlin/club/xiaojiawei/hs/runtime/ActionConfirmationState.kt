package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.core.ActionLogTracker
import club.xiaojiawei.hs.core.GameLogSession
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch

/**
 * 管理发出输入后的日志证据、子选择与确认时限。
 * @author 肖嘉威
 * @date 2026/11/26 15:13
 */
class ActionConfirmationState(
    private val dispatch: DispatchContext,
    val flow: ConfirmationFlow,
    private val timeout: Duration,
) {
    data class ObservationResult(val waiting: Boolean = false, val result: ActionResult? = null)

    var suspendedForChoice = false
        private set
    private var submittedTargetCount: Int? = null
    private var accepted = false
    private var unconfirmedPlacement: String? = null
    private var logDeadline: Instant? = null
    private var phaseDeadline: ActionLogTracker.PhaseDeadline? = null
    private var visualDeadline: Instant? = null

    @JvmOverloads
    fun inputSent(now: Instant, submittedTargets: Int? = null) {
        submittedTargetCount = submittedTargets
        flow.inputSent()
        visualDeadline = now.plus(timeout)
    }

    private var retryEnabled = dispatch.action() is GameAction.EndTurn
    private var endTurnRetryDue = false
    private var retryWaiter: CountDownLatch? = null

    fun endTurnRetryWaiter(): CountDownLatch? =
        if (endTurnRetryDue) null else retryWaiter ?: CountDownLatch(1).also { retryWaiter = it }

    private fun signalEndTurnRetry(due: Boolean) {
        endTurnRetryDue = due
        retryWaiter?.countDown()
        retryWaiter = null
    }

    fun stopEndTurnRetry() {
        retryEnabled = false
        signalEndTurnRetry(false)
    }

    fun canRetryEndTurn(feedback: ActionLogTracker.Confirmation?): Boolean =
        retryEnabled && !accepted &&
                (feedback?.actionId != dispatch.actionId() ||
                        feedback.status == ActionLogTracker.StatusEnum.WAITING && feedback.phaseDeadline == null) &&
                flow.stage in setOf(ConfirmationFlow.StageEnum.LOG, ConfirmationFlow.StageEnum.VISUAL) &&
                dispatch.validateBeforeSend().isEmpty

    fun retryEndTurnIfDue(click: () -> Boolean) {
        if (!endTurnRetryDue) return
        if (!click()) {
            stopEndTurnRetry()
            return
        }
        endTurnRetryDue = false
        visualDeadline = null
        logDeadline = null
    }

    fun inspect(frame: GameLogSession.Frame?, log: ActionLogTracker.Confirmation?, now: Instant): ObservationResult {
        endTurnRetryDue = false
        val snapshot = frame?.snapshot
        if (suspendedForChoice) {
            val initial = dispatch.sourceObservation.snapshot
            if (snapshot == null || snapshot.version.sessionId != initial.version.sessionId ||
                snapshot.version.epoch != initial.version.epoch || snapshot.turn != initial.turn
            ) return ObservationResult(result = result(ActionResult.StatusEnum.UNKNOWN, "等待选择的父动作所属上下文已失效"))
        }
        val beforeSendingAllTargets = flow.stage == ConfirmationFlow.StageEnum.INPUT &&
                (dispatch.action() as? GameAction.PlayCard)?.targetEntityIds?.size?.let { it > 1 } == true
        if (beforeSendingAllTargets) return ObservationResult(waiting = true)
        if (!accepted && log != null && log.actionId == dispatch.actionId()) {
            when (log.status) {
                ActionLogTracker.StatusEnum.OBSERVED -> {
                    accepted = true
                    flow.observeLog()
                    if (retryEnabled) stopEndTurnRetry()
                }

                ActionLogTracker.StatusEnum.ACCEPTED_AWAITING_CHOICE -> {
                    accepted = true
                    unconfirmedPlacement = log.reason
                }

                ActionLogTracker.StatusEnum.UNKNOWN, ActionLogTracker.StatusEnum.UNSUPPORTED -> if (flow.options.log == true) {
                    if (log.phaseDeadline != null) return ObservationResult(result = unknown(log.reason))
                    val timedOut = logDeadline?.let { !now.isBefore(it) } == true
                    return ObservationResult(result = if (timedOut) timeoutResult("日志确认超时")
                        else result(ActionResult.StatusEnum.UNKNOWN, log.reason))
                }

                ActionLogTracker.StatusEnum.WAITING -> {
                    phaseDeadline = log.phaseDeadline
                    if (phaseDeadline != null && retryEnabled) stopEndTurnRetry()
                }
            }
        }
        if (flow.stage == ConfirmationFlow.StageEnum.INPUT) return ObservationResult(waiting = true)
        val waitingChoice = frame?.decisionReady == true && snapshot?.choices?.values?.any {
            it.playerId == dispatch.decisionContext().playerId && it.status == ChoiceStatusEnum.OFFERED
        } == true
        if (accepted && waitingChoice) {
            if (suspendedForChoice) return ObservationResult(waiting = true)
            suspendedForChoice = true
            return ObservationResult(
                waiting = true,
                result = result(ActionResult.StatusEnum.ACCEPTED_AWAITING_CHOICE, "动作已接受，等待选择继续处理"),
            )
        }
        unconfirmedPlacement?.let { return ObservationResult(result = result(ActionResult.StatusEnum.UNKNOWN, it)) }
        if (flow.stage == ConfirmationFlow.StageEnum.VISUAL) {
            val deadline = visualDeadline ?: now.plus(timeout).also { visualDeadline = it }
            if (!now.isBefore(deadline)) {
                if (!canRetryEndTurn(log)) return ObservationResult(result = timeoutResult("视觉确认超时"))
                signalEndTurnRetry(true)
            }
        }
        return ObservationResult()
    }

    fun finish(now: Instant, startLog: (Instant, Duration) -> Unit, cancelLog: (String) -> Unit): ActionResult? {
        if (flow.stage == ConfirmationFlow.StageEnum.LOG) {
            endTurnRetryDue = false
            val phase = phaseDeadline
            val deadline = phase?.at ?: logDeadline ?: now.plus(timeout).also {
                logDeadline = it
                // EndTurn 的日志监听跨重试保留，由当前确认阶段管理超时。
                if (!retryEnabled) startLog(now, timeout)
            }
            if (!now.isBefore(deadline)) {
                if (canRetryEndTurn(null)) {
                    signalEndTurnRetry(true)
                    return null
                }
                if (phase != null) {
                    cancelLog(phase.description)
                    return unknown(phase.description)
                }
                val message = "日志确认超时"
                cancelLog(message)
                return timeoutResult(message)
            }
        }
        return completedResult()
    }

    fun completedResult(): ActionResult? = flow.result()?.let {
        ActionInputSequence.confirmationResult(dispatch.action(), it).copy(submittedTargetCount = submittedTargetCount)
    }

    fun unknown(detail: String): ActionResult = result(ActionResult.StatusEnum.UNKNOWN, detail)

    private fun timeoutResult(message: String) = result(ActionResult.StatusEnum.TIMED_OUT, message)

    private fun result(status: ActionResult.StatusEnum, detail: String) =
        ActionResult(dispatch.actionId(), status, detail, flow.evidence, submittedTargetCount)

    companion object {
        const val POLL_MILLIS = 25L
    }
}
