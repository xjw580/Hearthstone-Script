package club.xiaojiawei.hs.simulation.search

/**
 * 即使时钟不前进，也始终约束搜索工作量。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class SearchBudget(val iterations: Int, val depth: Int, val nodes: Int) {
    init {
        require(iterations >= 1 && depth >= 1 && nodes >= 2) { "Invalid search budget" }
    }

    fun iterations() = iterations
    fun depth() = depth
    fun nodes() = nodes
}
