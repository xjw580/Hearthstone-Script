package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.RelativeRect

/**
 * 以图像中心为原点的归一化区域
 * @author 肖嘉威
 * @date 2026/11/10 00:19
 */
data class NormalizedRect(
    /**
     * 横纵坐标分别以当前图像的宽、高为单位。
     */
    val left: Double,
    val right: Double,
    val top: Double,
    val bottom: Double,
    val angleDegrees: Double = 0.0,
) {
    init {
        require(listOf(left, right, top, bottom).all { it.isFinite() && it in -0.5..0.5 } &&
                left < right && top < bottom && angleDegrees.isFinite()) { "归一化区域或角度无效" }
    }

    internal fun pixels(width: Int, height: Int) = CoordinateTransform.viewport(width, height)
        .pixelRect(RelativeRect(left, top, right, bottom, angleDegrees))
}
