package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.sdk.Cancellation
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.cards.*
import java.time.Instant

/**
 * 比较当前招募动作及其后续一步在回合结束时的阵容。
 * @author 肖嘉威
 * @date 2026/11/22 19:01
 */
internal object RecruitLookahead {
    private const val WIDTH = 8

    fun choose(
        context: DecisionContext, actions: List<GameAction>, preferred: GameAction,
        retention: (EntitySnapshot) -> Int,
    ): GameAction {
        if (preferred !in actions || !searchable(preferred)) return preferred
        val roots = shortlist(listOf(preferred) + actions)
        if (roots.size < 2) return preferred
        val start = System.nanoTime()
        val stop = Cancellation {
            context.cancellation.isCancelled() || System.nanoTime() - start >= 800_000_000L ||
                    context.isExpired(Instant.now())
        }
        val budget = SimulationBudget(maxEffects = 512, cancellation = stop)
        val totals = DoubleArray(roots.size)
        val version = context.snapshot.version
        val seed = (context.playerId.toLong() shl 32) xor version.revision xor version.epoch
        val view = context.battlegrounds
        val affinities = (view.minions + view.hand + view.shop).associate { it.cardId to retention(it).coerceIn(0, 2400) / 120.0 }
        repeat(2) { sample ->
            if (stop.isCancelled()) return preferred
            val opened = context.planningSimulation(seed + sample * 104729L) as? SimulationOpenResult.Opened ?: return preferred
            val root = opened.session
            if (root.state.recruit?.playerId != context.playerId || root.state.step != "MAIN_ACTION") return preferred
            for ((index, action) in roots.withIndex()) {
                if (stop.isCancelled()) return preferred
                if (totals[index] == Double.NEGATIVE_INFINITY) continue
                val score = project(root, action, context.playerId, affinities, budget)
                if (score == null && index == 0) return preferred
                totals[index] += score ?: Double.NEGATIVE_INFINITY
            }
        }
        context.cancellation.throwIfCancelled()
        if (stop.isCancelled()) return preferred
        return roots[totals.indices.maxBy { totals[it] }]
    }

    private fun project(
        root: SimulationSession, action: GameAction, player: Int,
        affinities: Map<String, Double>, budget: SimulationBudget,
    ): Double? {
        val branch = root.fork()
        if (branch.resolveRoot(action, budget) !is ResolutionResult.Completed) return null
        fun finish(session: SimulationSession): Double? {
            val result = session.resolve(SimulationAction.EndRecruit(player), budget) as? ResolutionResult.Completed ?: return null
            return value(result.state, player, affinities)
        }
        var best = finish(branch.fork())
        val next = branch.candidates(player) as? CandidateResult.Available ?: return best
        val actions = next.actions.filterIsInstance<SimulationAction.Recruit>().map { it.action }
        for (second in shortlist(actions)) {
            if (budget.cancellation.isCancelled()) return null
            val child = branch.fork()
            if (child.resolveRoot(second, budget) !is ResolutionResult.Completed) continue
            val score = finish(child) ?: continue
            if (best == null || score > best) best = score
        }
        return best
    }

    private fun searchable(action: GameAction) = action is GameAction.Buy || action is GameAction.PlayCard ||
            action is GameAction.Sell || action is GameAction.UsePower || action is GameAction.UpgradeTavern ||
            action is GameAction.Refresh

    private fun shortlist(actions: List<GameAction>): List<GameAction> {
        val available = actions.filter(::searchable).distinct()
        // 优先比较不同的牌和目标，再用剩余名额比较同一张牌的站位。
        val different = available.distinctBy {
            if (it is GameAction.PlayCard) listOf(it.entityId, it.targetEntityIds, it.choiceEntityId, it.magneticTargetEntityId) else it
        }
        return (different.distinctBy { it.javaClass } + different + available).distinct().take(WIDTH)
    }

    private fun value(state: SimulationState, player: Int, affinities: Map<String, Double>): Double {
        val owner = state.player(player) ?: return Double.NEGATIVE_INFINITY
        var score = (owner.number("PLAYER_TECH_LEVEL") ?: 1) * 5.0
        for (card in state.entities.values) {
            if (card.controllerId != player || card.zone !in setOf("PLAY", "HAND")) continue
            val attack = (card.number("ATK") ?: 0).toDouble()
            val health = ((card.number("HEALTH") ?: 0).toDouble() - (card.number("DAMAGE") ?: 0)).coerceAtLeast(0.0)
            when (card.tags["CARDTYPE"]) {
                "HERO" -> if (card.zone == "PLAY") score += (health + (card.number("ARMOR") ?: 0)) * 2
                "MINION" -> {
                    var strength = attack + health + (affinities[card.cardId] ?: 0.0)
                    if (card.number("DIVINE_SHIELD") == 1) strength += attack
                    if (card.number("WINDFURY") == 1) strength += attack * 0.5
                    if (card.number("REBORN") == 1) strength += 2.0
                    score += strength * if (card.zone == "PLAY") 1.0 else 0.35
                }
                "SPELL", "BATTLEGROUND_SPELL" -> if (card.zone == "HAND") score += 1.0
            }
        }
        return score
    }
}
