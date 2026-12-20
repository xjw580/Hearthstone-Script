package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.core.ActionLogTracker
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.runtime.ActionConfirmationState
import club.xiaojiawei.hs.runtime.ActionInputSequence
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.ConfirmationFlow
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import club.xiaojiawei.hs.runtime.Observation
import club.xiaojiawei.hs.sdk.ConfirmationEvidence
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch

/**
 * 跟踪可撤销的动作选择，提交最终输入后结束选择。
 * @author 肖嘉威
 * @date 2026/11/27 12:28
 */
class ActionSelection(private val dispatch: DispatchContext) {
    var pending = false
        private set

    fun beforeSend(leavesSelection: Boolean) {
        pending = leavesSelection
    }

    fun canCancel(): Boolean = pending && dispatch.validateInteractionContinuation().isEmpty

    fun cancel(stillCurrent: () -> Boolean = { true }, cancelSelection: () -> Unit): Boolean {
        if (!canCancel() || !stillCurrent()) return false
        pending = false
        cancelSelection()
        return true
    }
}

class ActionInputProgress(private val dispatch: DispatchContext) {
    val actionId = dispatch.actionId()
    val sequence = ActionInputSequence(dispatch)
    val selection = ActionSelection(dispatch)

    private var started = false
    private var stopped: String? = null

    @Synchronized
    fun begin(commitsAction: Boolean = true): Boolean {
        checkRunning()
        val previous = started
        started = started || commitsAction
        return previous
    }

    @Synchronized
    fun restoreUndeliveredInput(previous: Boolean) {
        started = previous
    }

    @Synchronized
    fun stop(reason: String): Boolean {
        stopped = reason
        return started
    }

    @Synchronized
    fun checkRunning() {
        stopped?.let { throw GameResponseUnavailable(it) }
    }

    @Synchronized
    fun interrupted(detail: String): ActionResult = failure(detail, started)

    @Synchronized
    fun rejected(detail: String): ActionResult = failure(
        detail, started && (selection.pending || dispatch.validateInteractionContinuation().isPresent),
    )

    fun unexpected(failure: Throwable): ActionResult {
        if (failure !is Exception || failure is CancellationException || failure is InterruptedException) throw failure
        if (failure is ActionSlots.BoardLayoutException) {
            val result = interrupted(failure.message.orEmpty())
            return if (result.status == ActionResult.StatusEnum.REJECTED) result.copy(boardRejection = failure.rejection)
            else result
        }
        if (failure is ActionSlots.MagneticTargetUnavailable || failure is GameActionPlan.TargetUnavailable)
            return rejected(failure.message.orEmpty())
        return interrupted(failure.message ?: failure.javaClass.simpleName)
    }

    private fun failure(detail: String, mayHaveCommitted: Boolean): ActionResult {
        val count = sequence.submittedTargetCount
        val interruptedTargets = sequence.multipleTargets && started
        return interruptedAction(
            actionId,
            if (interruptedTargets) "已发送 $count 个目标点击，连续指向中断：$detail" else detail,
            mayHaveCommitted || interruptedTargets || count > 0,
            submittedTargetCount = count,
        )
    }

    companion object {
        fun timeoutResult(actionId: String, progress: ActionInputProgress?, responseAvailable: Boolean): ActionResult? {
            val unsent = "游戏响应等待超过动作期限，未发送输入"
            if (progress == null) return if (responseAvailable) null else interruptedAction(actionId, unsent, false)
            return synchronized(progress) {
                val started = progress.stop("动作执行期限已结束，未发送后续输入")
                if (responseAvailable) null
                else progress.interrupted(if (started) "游戏响应等待超过动作期限，已发送输入的结果未知" else unsent)
            }
        }
    }
}

fun interruptedAction(
    actionId: String,
    detail: String,
    mayHaveCommitted: Boolean,
    submittedTargetCount: Int? = null,
): ActionResult = ActionResult(
    actionId,
    if (mayHaveCommitted) ActionResult.StatusEnum.UNKNOWN else ActionResult.StatusEnum.REJECTED,
    detail,
    submittedTargetCount = submittedTargetCount,
)

fun retryEndTurn(
    whilePending: ((ActionConfirmationState) -> Unit) -> Boolean,
    prepare: () -> Unit = {},
    afterAttempt: () -> Unit = {},
    click: () -> Boolean,
) {
    try {
        while (true) {
            var waiter: CountDownLatch? = null
            if (!whilePending { waiter = it.endTurnRetryWaiter() }) return
            val pending = waiter
            if (pending != null) {
                pending.await()
                continue
            }
            try {
                prepare()
                if (!whilePending { it.retryEndTurnIfDue(click) }) return
            } finally {
                afterAttempt()
            }
        }
    } catch (failure: Exception) {
        if (failure is InterruptedException || failure is CancellationException) throw failure
        LoggerFactory.getLogger(ActionConfirmationState::class.java).warn("结束回合重试失败", failure)
    } finally {
        whilePending { it.stopEndTurnRetry() }
    }
}

fun ActionConfirmationState.advance(
    frame: GameLogSession.Frame?,
    feedback: ActionLogTracker.Confirmation?,
    now: Instant,
    checkVisual: () -> Boolean = { false },
    startLog: (Instant, Duration) -> Unit,
    cancelLog: (String) -> Unit,
): ActionResult? {
    val update = inspect(frame, feedback, now)
    update.result?.let { return it }
    if (update.waiting) return null
    if (flow.stage == ConfirmationFlow.StageEnum.VISUAL) {
        try {
            if (checkVisual()) flow.observeVisual()
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is InterruptedException) throw failure
            val detail = "动作视觉确认失败：${failure.message ?: failure.javaClass.simpleName}"
            if (!flow.useLogOnly()) return unknown(detail)
            LoggerFactory.getLogger(ActionConfirmationState::class.java).warn("{}，按日志确认", detail)
        }
    }
    return finish(now, startLog, cancelLog)
}

enum class CardPlaySubmissionEnum {
    IN_HAND,
    ACCEPTED,
    UNCERTAIN,
}

fun selectionStillCurrent(
    dispatch: DispatchContext,
    before: Observation,
    current: Observation = dispatch.latestObservation(),
): Boolean {
    val original = before.snapshot
    val state = current.snapshot
    return original.version.sessionId == state.version.sessionId && original.version.epoch == state.version.epoch &&
            original.turn == state.turn && (dispatch.action() !is GameAction.PlayCard ||
            cardPlaySubmission(dispatch, before, current) == CardPlaySubmissionEnum.IN_HAND)
}

class MinionInputInterrupted(private val acceptedByLog: Boolean, message: String) : IllegalStateException(message) {
    fun result(actionId: String) = ActionResult(
        actionId, ActionResult.StatusEnum.UNKNOWN, message.orEmpty(), ConfirmationEvidence(log = acceptedByLog),
    )
}

fun checkUncommittedMinion(dispatch: DispatchContext, before: Observation) {
    when (cardPlaySubmission(dispatch, before)) {
        CardPlaySubmissionEnum.IN_HAND -> Unit
        CardPlaySubmissionEnum.ACCEPTED -> throw MinionInputInterrupted(
            true, "日志已接受随从出牌，战吼目标尚未完成确认；不能作为未执行动作重试"
        )
        CardPlaySubmissionEnum.UNCERTAIN -> throw MinionInputInterrupted(
            false, "战吼目标提交前来源已离开手牌，无法确认出牌是否接受；跳过本次输入"
        )
    }
}

fun cardPlaySubmission(
    dispatch: DispatchContext,
    before: Observation,
    current: Observation = dispatch.latestObservation(),
): CardPlaySubmissionEnum {
    val action = dispatch.action() as GameAction.PlayCard
    if (current.snapshot.version.sessionId != before.snapshot.version.sessionId ||
        current.snapshot.version.epoch != before.snapshot.version.epoch
    ) return CardPlaySubmissionEnum.UNCERTAIN
    val accepted = current.history.plays.any {
        it.entityId == action.entityId && it.playerId == dispatch.decisionContext().playerId &&
                it.eventCursor.index > before.history.cursor.index
    }
    val source = current.snapshot.entities[action.entityId]
    val previous = before.snapshot.entities[action.entityId]
    return when {
        accepted -> CardPlaySubmissionEnum.ACCEPTED
        source != null && previous != null && source.zone == ZoneEnum.HAND &&
                source.cardId == previous.cardId && source.controllerId == previous.controllerId ->
            CardPlaySubmissionEnum.IN_HAND

        else -> CardPlaySubmissionEnum.UNCERTAIN
    }
}
