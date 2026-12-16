package club.xiaojiawei.hs.common.geometry

/**
 * 战场槽位的横向识别范围。
 * @author 肖嘉威
 * @date 2026/11/26 17:22
 */
object BoardSlots {
    /**
     * 以相邻槽位中心的中点分界，首尾槽位延伸到给定边界。
     */
    fun ownershipSpan(
        index: Int,
        count: Int,
        left: Double,
        right: Double,
        center: (Int) -> Double,
    ): ClosedFloatingPointRange<Double> {
        require(index in 0 until count) { "识别槽位无效" }
        val start = if (index == 0) left else (center(index - 1) + center(index)) / 2
        val end = if (index == count - 1) right else (center(index) + center(index + 1)) / 2
        return start..end
    }
}
