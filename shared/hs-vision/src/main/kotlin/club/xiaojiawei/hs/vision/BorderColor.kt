package club.xiaojiawei.hs.vision

/**
 * HSV 颜色区间及最小命中覆盖率
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class BorderColor(
    val hueMin: Double, val hueMax: Double, val saturationMin: Double, val saturationMax: Double,
    val valueMin: Double, val valueMax: Double, val minCoverage: Double
)
