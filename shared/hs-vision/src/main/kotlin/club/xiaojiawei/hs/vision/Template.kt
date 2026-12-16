package club.xiaojiawei.hs.vision

/**
 * 模板参考尺寸及去均值灰度数据
 * @author 肖嘉威
 * @date 2026/11/10 10:42
 */
class Template(
    val referenceHeight: Int,
    val width: Int,
    val height: Int,
    val centered: DoubleArray,
) {
    val energy: Double = centered.sumOf { it * it }
}
