package club.xiaojiawei.hs.simulation

import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.sdk.cards.*
import java.util.UUID
import java.util.concurrent.CancellationException

/**
 * 在独立的招募分支上运行酒馆策略会话
 * @author 肖嘉威
 * @date 2026/11/22 01:38
 */
class TavernStrategyRunner(
    /**
     * 尚未启动的策略会话，由运行器发出生命周期与动作反馈并在 close 时释放。
     */
    private val strategy: StrategySession,
    simulation: SimulationSession,
) : AutoCloseable {
    private val branch = simulation.fork()
    private val player = requireNotNull(branch.state.recruit) { "离线招募需要酒馆模拟状态" }.playerId
    private val completed = mutableListOf<SimulationAction>()
    private var version = StateVersion("offline-recruit-${UUID.randomUUID()}", 0, 0)
    private var pending: Stop.Unresolved? = null
    private var closed = false

    val state: SimulationState get() = branch.state
    val actions: List<SimulationAction> get() = completed.toList()

    sealed interface Stop {
        data object Finished : Stop
        data object StepLimit : Stop
        data object Cancelled : Stop
        data class Waiting(val reason: String) : Stop
        data class InvalidAction(val action: GameAction) : Stop
        data class MissingInformation(val request: InformationRequest) : Stop
        data class Unsupported(val issue: SimulationIssue) : Stop
        /**
         * 本次动作尚未完成。待答请求使用 run 的 answer 续算，结算成功后才记录动作并反馈策略。
         */
        data class Unresolved(val action: SimulationAction, val result: ResolutionResult) : Stop
    }

    init {
        strategy.onSessionStart(SessionStart(version, player))
    }

    /**
     * 最多结算 maxSteps 个动作，含招募开始与结束。通过 answer 回答上一次挂起的请求。
     */
    fun run(
        maxSteps: Int = 128,
        budget: SimulationBudget = SimulationBudget(),
        answer: ResolutionInput? = null,
    ): Stop {
        check(!closed) { "离线招募会话已关闭" }
        require(maxSteps >= 0) { "动作预算不能为负数" }
        require(answer == null || pending != null) { "当前没有等待回答的结算" }
        var input = answer
        repeat(maxSteps) {
            if (budget.cancellation.isCancelled()) return Stop.Cancelled
            if (state.step == "MAIN_CLEANUP") return Stop.Finished
            val previous = pending
            if (previous != null) {
                val reply = input ?: return previous
                val continuation = when (val result = previous.result) {
                    is ResolutionResult.PendingChoice -> result.continuation
                    is ResolutionResult.PendingRandom -> result.continuation
                    is ResolutionResult.PendingInformation -> result.continuation
                    else -> error("当前结算没有等待回答")
                }
                input = null
                record(previous.action, continuation.resume(reply, budget))?.let { return it }
            } else {
                advance(budget)?.let { return it }
            }
        }
        return if (state.step == "MAIN_CLEANUP") Stop.Finished else Stop.StepLimit
    }

    private fun advance(budget: SimulationBudget): Stop? {
        val recruit = requireNotNull(state.recruit)
        if (state.step !in listOf("MAIN_READY", "MAIN_START_TRIGGERS", "MAIN_ACTION") || state.currentPlayerId != player)
            return Stop.Waiting("等待己方招募阶段")
        val available = when (val candidates = branch.candidates(player)) {
            is CandidateResult.PendingInformation -> return Stop.MissingInformation(candidates.request)
            is CandidateResult.Unsupported -> return Stop.Unsupported(candidates.issue)
            is CandidateResult.Available -> candidates.actions
        }
        val start = available.singleOrNull() as? SimulationAction.StartRecruit
        if (start != null) return resolve(start, budget)
        val legal = available.map { candidate ->
            (candidate as? SimulationAction.Recruit)?.action ?: return Stop.Unsupported(
                SimulationIssue("TAVERN_STRATEGY_ACTION", "当前招募阶段无法派发该模拟动作：$candidate")
            )
        }
        val offer = (recruit.timewarpOffer ?: recruit.trinketOffer)?.takeIf { it.status == ChoiceStatusEnum.OFFERED }
        if (legal.isEmpty()) {
            return if (state.step == "MAIN_ACTION" && offer == null) resolve(SimulationAction.EndRecruit(player), budget)
            else Stop.Waiting("等待招募开始或选择候选")
        }
        val context = state.recruitDecisionContext(version, legal, decisionId(version), budget.cancellation, offer, branch.fork())
        val decision = try {
            strategy.decide(context)
        } catch (cancelled: CancellationException) {
            if (budget.cancellation.isCancelled()) return Stop.Cancelled
            throw cancelled
        }
        if (budget.cancellation.isCancelled()) return Stop.Cancelled
        val action = when (decision) {
            is Decision.Action -> {
                if (decision.action !in legal || decision.basedOn != null && decision.basedOn !== context.observation) {
                    feedback(decision.action, ActionFeedback.StatusEnum.REJECTED, version, "动作不在当前离线招募选项中")
                    return Stop.InvalidAction(decision.action)
                }
                SimulationAction.Recruit(decision.action)
            }
            is Decision.Wait -> {
                if (state.step != "MAIN_ACTION" || offer != null || !decision.recruitComplete)
                    return Stop.Waiting(decision.reason)
                SimulationAction.EndRecruit(player)
            }
        }
        return resolve(action, budget)
    }

    private fun resolve(action: SimulationAction, budget: SimulationBudget): Stop? =
        record(action, branch.resolve(action, budget))

    private fun record(action: SimulationAction, result: ResolutionResult): Stop? {
        pending = null
        if (result !is ResolutionResult.Completed) {
            val stopped = Stop.Unresolved(action, result)
            if (result is ResolutionResult.PendingChoice || result is ResolutionResult.PendingInformation ||
                result is ResolutionResult.PendingRandom) pending = stopped
            return stopped
        }
        val source = version
        version = StateVersion(source.sessionId, source.epoch, Math.incrementExact(source.revision))
        completed += action
        if (action is SimulationAction.Recruit)
            feedback(action.action, ActionFeedback.StatusEnum.CONFIRMED, source, "离线招募动作已结算")
        return null
    }

    private fun decisionId(version: StateVersion) = "${version.sessionId}-${version.revision}"

    private fun feedback(action: GameAction, status: ActionFeedback.StatusEnum, source: StateVersion, detail: String) {
        val id = decisionId(source)
        strategy.onActionFeedback(ActionFeedback(id, id, action, source, version, status, detail))
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            strategy.onSessionEnd(SessionEnd(SessionEnd.ReasonEnum.HOST_CLOSED, null))
        } finally {
            strategy.close()
        }
    }
}
