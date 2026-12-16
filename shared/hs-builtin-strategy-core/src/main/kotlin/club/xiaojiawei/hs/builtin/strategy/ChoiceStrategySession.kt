package club.xiaojiawei.hs.builtin.strategy

import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.sdk.*
import java.time.Clock
import java.util.concurrent.TimeUnit

/**
 * 按策略优先级循环尝试当前选择的候选。
 * @author 肖嘉威
 * @date 2026/12/5 11:10
 */
abstract class ChoiceStrategySession(clock: Clock = Clock.systemUTC()) : RoutedStrategySession(clock) {
    private var options = emptySet<GameAction>()
    private val failed = mutableSetOf<GameAction>()
    private var confirmed = false
    private var decisionId: DecisionId? = null
    private var rejectedAt: Long? = null

    protected fun chooseRanked(context: DecisionContext, choice: ChoiceContext, ranked: List<EntitySnapshot>): Decision {
        val count = choice.minChoices
        val decisions = if (count == 1) ranked.map { choice.choose(it) } else listOf(choice.choose(ranked.take(count)))
        return chooseRanked(context, decisions)
    }

    protected fun chooseRanked(context: DecisionContext, decisions: List<Decision.Action>): Decision {
        val current = decisions.mapTo(mutableSetOf()) { it.action }
        if (current != options) {
            options = current
            failed.clear()
            confirmed = false
            rejectedAt = null
        }
        if (confirmed) return Decision.Wait("当前选择已确认")
        rejectedAt?.let { time ->
            val remaining = TimeUnit.MILLISECONDS.toNanos(250) - (System.nanoTime() - time)
            if (remaining > 0) TimeUnit.NANOSECONDS.sleep(remaining)
            context.cancellation.throwIfCancelled()
            rejectedAt = null
        }
        decisionId = context.decisionId
        return decisions.firstOrNull { it.action !in failed } ?: run {
            failed.clear()
            decisions.first()
        }
    }

    override fun onActionFeedback(feedback: ActionFeedback) {
        if (feedback.action !in options) return
        if (feedback.status == ActionFeedback.StatusEnum.CONFIRMED) {
            confirmed = true
            decisionId = null
            return
        }
        if (feedback.decisionId != decisionId) return
        when (feedback.status) {
            ActionFeedback.StatusEnum.REJECTED, ActionFeedback.StatusEnum.UNKNOWN, ActionFeedback.StatusEnum.TIMED_OUT -> {
                failed += feedback.action
                if (feedback.status == ActionFeedback.StatusEnum.REJECTED) rejectedAt = System.nanoTime()
            }
            ActionFeedback.StatusEnum.EXECUTED -> failed.clear()
            else -> return
        }
        decisionId = null
    }
}
