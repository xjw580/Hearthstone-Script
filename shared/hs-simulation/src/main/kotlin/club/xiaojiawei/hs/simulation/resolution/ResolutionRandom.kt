package club.xiaojiawei.hs.simulation.resolution

/**
 * 分支独占的 SplitMix64 随机游标；复制游标即可从同一位置重放。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class ResolutionRandom(var state: Long) {
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "随机候选不能为空" }
        while (true) {
            state += -7046029254386353131L
            var value = state
            value = (value xor (value ushr 30)) * -4658895280553007687L
            value = (value xor (value ushr 27)) * -7723592293110705685L
            val bits = (value xor (value ushr 31)) ushr 1
            val selected = bits % bound
            if (bits - selected + (bound - 1) >= 0L) return selected.toInt()
        }
    }
}
