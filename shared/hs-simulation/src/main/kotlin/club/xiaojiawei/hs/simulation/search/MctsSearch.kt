package club.xiaojiawei.hs.simulation.search

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.Cancellation
import club.xiaojiawei.hs.sdk.cards.*
import java.time.Clock
import java.time.Instant
import java.util.SplittableRandom
import java.util.concurrent.CancellationException
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 有界开放环 UCT；真实根动作与模拟后续动作分别建模。
 * 未完成的结算不能提交状态，也不能拿结算前状态冒充搜索结果。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class MctsSearch {
    fun search(
        observation: GameSnapshot, playerId: Int, rootActions: List<GameAction>, model: SearchModel,
        budget: SearchBudget, deadline: Instant, clock: Clock, cancellation: Cancellation, seed: Long,
        workLimit: Int = 10_000,
    ): SearchResult {
        require(playerId > 0) { "玩家编号必须为正数" }
        val rootMoves = rootActions.distinct().map { Move.Root(it) }
        if (rootMoves.isEmpty()) return SearchResult(null, 0, 1, SearchResult.StopReasonEnum.EMPTY_ROOT, emptyList(), emptyList())
        val root = Node()
        val rootStats = Node()
        rootMoves.forEach { rootStats.children[it] = Node() }
        val limitations = linkedSetOf<String>()
        val failedRoots = linkedMapOf<GameAction, Int>()
        val random = SplittableRandom(seed)
        var nodes = 1
        var completed = 0
        var reason = SearchResult.StopReasonEnum.ITERATION_LIMIT
        var failed = false
        var lastFailure = SearchResult.StopReasonEnum.UNSUPPORTED
        val resolutionBudget = SimulationBudget(workLimit, Cancellation {
            cancellation.isCancelled() || !clock.instant().isBefore(deadline)
        })
        for (iteration in 0 until budget.iterations) {
            cancellation.throwIfCancelled()
            if (!clock.instant().isBefore(deadline)) { reason = SearchResult.StopReasonEnum.DEADLINE; break }
            val availableRoots = rootMoves.filter { it.action !in failedRoots }
            if (availableRoots.isEmpty()) { reason = lastFailure; break }
            val opened = model.branch(observation, random.nextLong())
            cancellation.throwIfCancelled()
            if (!clock.instant().isBefore(deadline)) { reason = SearchResult.StopReasonEnum.DEADLINE; break }
            val branch = when (opened) {
                is SimulationOpenResult.Opened -> opened.session
                is SimulationOpenResult.PendingInformation -> {
                    limitations += opened.request.message
                    reason = SearchResult.StopReasonEnum.INFORMATION_REQUIRED
                    failed = true
                    break
                }
                is SimulationOpenResult.Unsupported -> {
                    limitations += opened.issue.message
                    reason = SearchResult.StopReasonEnum.UNSUPPORTED
                    failed = true
                    break
                }
            }
            val path = mutableListOf(rootStats)
            var current = root
            var rollout = false
            var valid = true
            for (depth in 0 until budget.depth) {
                cancellation.throwIfCancelled()
                if (!clock.instant().isBefore(deadline)) {
                    reason = SearchResult.StopReasonEnum.DEADLINE
                    valid = false
                    break
                }
                val candidates = (if (depth == 0) availableRoots else when (val available = branch.candidates(playerId)) {
                    is CandidateResult.Available -> available.actions.distinct().map { Move.Simulated(it) }
                    is CandidateResult.PendingInformation -> {
                        limitations += available.request.message
                        break
                    }
                    is CandidateResult.Unsupported -> {
                        limitations += available.issue.message
                        break
                    }
                }).toMutableList<Move>()
                if (candidates.isEmpty()) break
                var resolved = false
                while (candidates.isNotEmpty()) {
                    cancellation.throwIfCancelled()
                    if (!clock.instant().isBefore(deadline)) {
                        reason = SearchResult.StopReasonEnum.DEADLINE
                        valid = false
                        break
                    }
                    val action = if (rollout) {
                        val continuing = candidates.filterNot { it is Move.Simulated && it.action is SimulationAction.EndTurn }
                        val pool = if (continuing.isNotEmpty() && random.nextInt(5) != 0) continuing else candidates
                        pool[random.nextInt(pool.size)]
                    } else select(if (depth == 0) rootStats else current, candidates, random)
                    val result = when (action) {
                        is Move.Root -> branch.resolveRoot(action.action, resolutionBudget)
                        is Move.Simulated -> branch.resolve(action.action, resolutionBudget)
                    }
                    cancellation.throwIfCancelled()
                    if (!clock.instant().isBefore(deadline)) {
                        reason = SearchResult.StopReasonEnum.DEADLINE
                        valid = false
                        break
                    }
                    if (result !is ResolutionResult.Completed) {
                        lastFailure = failure(result, limitations)
                        if (action is Move.Root) failedRoots.merge(action.action, 1, Int::plus)
                        candidates.remove(action)
                        continue
                    }
                    if (!rollout) {
                        if (depth == 0) path += rootStats.children.getValue(action)
                        var child = current.children[action]
                        if (child == null && nodes < budget.nodes) {
                            child = Node()
                            current.children[action] = child
                            nodes++
                            rollout = true
                        } else if (child == null) rollout = true
                        if (child != null) { path += child; current = child }
                    }
                    resolved = true
                    break
                }
                if (!valid) break
                if (!resolved) {
                    // 后续动作均不可模拟时，只评估已经完成的路径；根动作未执行则不计入样本。
                    if (depth == 0) { valid = false; reason = lastFailure }
                    break
                }
            }
            if (valid) {
                cancellation.throwIfCancelled()
                if (!clock.instant().isBefore(deadline)) {
                    reason = SearchResult.StopReasonEnum.DEADLINE
                    break
                }
                val utility = model.utility(branch.state, playerId)
                cancellation.throwIfCancelled()
                if (!clock.instant().isBefore(deadline)) {
                    reason = SearchResult.StopReasonEnum.DEADLINE
                    break
                }
                require(utility.isFinite() && utility in -1.0..1.0) { "搜索评分必须是[-1, 1]内的有限数值" }
                for (visited in path) { visited.visits++; visited.total += utility }
                completed++
            }
            if (reason == SearchResult.StopReasonEnum.DEADLINE || rootMoves.all { it.action in failedRoots }) break
        }
        val estimates = rootMoves.map { move ->
            val node = rootStats.children[move]
            SearchResult.ActionEstimate(move.action, node?.visits ?: 0,
                if (node == null || node.visits == 0) 0.0 else node.total / node.visits, failedRoots[move.action] ?: 0)
        }
        val best = if (failed) null else estimates.filter { it.visits > 0 && it.unsupportedSamples == 0 }
            .maxWithOrNull(compareBy<SearchResult.ActionEstimate> { it.visits }.thenBy { it.meanUtility })?.action
        return SearchResult(best, completed, nodes, reason, estimates, limitations.toList())
    }

    private fun failure(result: ResolutionResult, limitations: MutableSet<String>): SearchResult.StopReasonEnum = when (result) {
        is ResolutionResult.Unsupported -> { limitations += result.issue.message; SearchResult.StopReasonEnum.UNSUPPORTED }
        is ResolutionResult.PendingInformation -> { limitations += result.request.message; SearchResult.StopReasonEnum.INFORMATION_REQUIRED }
        is ResolutionResult.PendingChoice -> { limitations += "搜索需要显式选择：${result.request.key}"; SearchResult.StopReasonEnum.CHOICE_REQUIRED }
        is ResolutionResult.PendingRandom -> { limitations += "搜索采样模式仍请求随机结果：${result.request.key}"; SearchResult.StopReasonEnum.RANDOM_REQUIRED }
        is ResolutionResult.BudgetExhausted -> { limitations += "单个动作结算超过效果预算"; SearchResult.StopReasonEnum.RESOLUTION_BUDGET }
        is ResolutionResult.Cancelled -> throw CancellationException("模拟结算已取消")
        is ResolutionResult.Completed -> error("已完成的结算没有失败原因")
    }

    private fun select(node: Node, candidates: List<Move>, random: SplittableRandom): Move {
        val unvisited = candidates.filter { node.children[it]?.visits?.let { count -> count == 0 } ?: true }
        if (unvisited.isNotEmpty()) return unvisited[random.nextInt(unvisited.size)]
        return candidates.maxBy { action ->
            val child = node.children.getValue(action)
            child.total / child.visits + sqrt(2 * ln(max(1, node.visits).toDouble()) / child.visits)
        }
    }

    private sealed interface Move {
        data class Root(val action: GameAction) : Move
        data class Simulated(val action: SimulationAction) : Move
    }
    private class Node {
        val children = linkedMapOf<Move, Node>()
        var visits = 0
        var total = 0.0
    }
}
