package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.util.SearchSettings
import club.xiaojiawei.hs.sdk.Cancellation
import club.xiaojiawei.hs.sdk.cards.RuleSet
import club.xiaojiawei.hs.sdk.cards.SimulationService
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.simulation.search.CurrentTurnModel
import club.xiaojiawei.hs.simulation.search.MctsSearch
import club.xiaojiawei.hs.simulation.search.SearchResult
import java.lang.Long
import java.time.Clock
import java.util.concurrent.CancellationException

/**
 * 单局有界搜索策略；预算到达时采用已有搜索结果。
 * 诊断不可变，模拟状态始终不作为宿主观测。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class SearchStrategySession(
    private val clock: Clock,
    private val rules: RuleSet,
    private val simulation: SimulationService,
) : CommonStrategySession(clock) {
    private lateinit var settings: SearchSettings

    @Volatile
    private var closed = false
    @Volatile
    var lastSearch: SearchResult? = null
        private set

    override fun beforeDecision(context: DecisionContext): Decision? {
        super.beforeDecision(context)?.let { return it }
        check(!closed) { "Search strategy session is closed" }
        lastSearch = null
        settings = SearchSettings.parse(context.configSnapshot)
        return null
    }

    override fun onTurn(context: DecisionContext): Decision {
        val actionView = context.actions
        val roots = actionView.all
        if (roots.isEmpty()) return Decision.Wait("搜索没有可用根动作：${actionView.coverage.issues}")
        val limit = clock.instant().plusMillis(settings.maxMillis.toLong())
        val deadline = minOf(context.deadline, limit)
        val guarded = Cancellation { closed || context.cancellation.isCancelled() }
        val model = CurrentTurnModel(simulation, rules)
        val version = context.snapshot.version
        val seed = settings.seed xor version.sessionId.hashCode().toLong() xor Long.rotateLeft(
            version.epoch,
            17
        ) xor version.revision
        val report = MctsSearch().search(
            context.snapshot,
            context.playerId,
            roots,
            model,
            settings.budget,
            deadline,
            clock,
            guarded,
            seed,
            settings.workLimit
        )
        lastSearch = report
        guarded.throwIfCancelled()
        val selected =
            report.action ?: return Decision.Wait("搜索没有有效结果：${report.stopReason}，${report.limitations}")
        return finish(context, Decision.Action(selected))
    }

    private fun finish(context: DecisionContext, decision: Decision): Decision {
        context.cancellation.throwIfCancelled()
        if (closed) throw CancellationException("Search session was closed")
        return if (context.isExpired(clock.instant())) Decision.Wait("SEARCH_WAIT: host decision deadline expired") else decision
    }

    override fun close() {
        closed = true; super.close()
    }
}
