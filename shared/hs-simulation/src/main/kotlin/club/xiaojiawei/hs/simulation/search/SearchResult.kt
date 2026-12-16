package club.xiaojiawei.hs.simulation.search

import club.xiaojiawei.hs.api.GameAction

/**
 * 动作为空表示根节点没有得到受支持的模拟；访问次数为证据而非胜率。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class SearchResult(
    val action: GameAction?,
    val completedIterations: Int,
    val nodes: Int,
    val stopReason: StopReasonEnum,
    estimates: List<ActionEstimate>,
    limitations: List<String>,
) {
    val estimates: List<ActionEstimate> = java.util.List.copyOf(estimates)
    val limitations: List<String> = java.util.List.copyOf(limitations)

    enum class StopReasonEnum { ITERATION_LIMIT, DEADLINE, EMPTY_ROOT, UNSUPPORTED, INFORMATION_REQUIRED, CHOICE_REQUIRED, RANDOM_REQUIRED, RESOLUTION_BUDGET }

    data class ActionEstimate(val action: GameAction, val visits: Int, val meanUtility: Double, val unsupportedSamples: Int) {
        fun action() = action
        fun visits() = visits
        fun meanUtility() = meanUtility
        fun unsupportedSamples() = unsupportedSamples
    }

    fun action() = action
    fun completedIterations() = completedIterations
    fun nodes() = nodes
    fun stopReason() = stopReason
    fun estimates() = estimates
    fun limitations() = limitations

    override fun equals(other: Any?) = other is SearchResult && action == other.action &&
        completedIterations == other.completedIterations && nodes == other.nodes && stopReason == other.stopReason &&
        estimates == other.estimates && limitations == other.limitations

    override fun hashCode() = java.util.Objects.hash(action, completedIterations, nodes, stopReason, estimates, limitations)
    override fun toString() = "SearchResult[action=$action, completedIterations=$completedIterations, nodes=$nodes, stopReason=$stopReason, estimates=$estimates, limitations=$limitations]"
}
