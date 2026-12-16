package club.xiaojiawei.hs.common.geometry

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 绕中心顺时针旋转的像素矩形。
 * @author 肖嘉威
 * @date 2026/12/9 19:27
 */
data class RotatedRect(
    val centerX: Double,
    val centerY: Double,
    val width: Double,
    val height: Double,
    val angleDegrees: Double,
) {
    private val radians = Math.toRadians(angleDegrees % 360)
    private val cos = cos(radians)
    private val sin = sin(radians)
    private val halfWidth = width / 2
    private val halfHeight = height / 2

    fun point(localX: Double, localY: Double): Pair<Double, Double> =
        (centerX + localX * cos - localY * sin) to (centerY + localX * sin + localY * cos)

    fun localX(x: Double, y: Double): Double = (x - centerX) * cos + (y - centerY) * sin

    fun localY(x: Double, y: Double): Double = (y - centerY) * cos - (x - centerX) * sin

    fun corners(): List<Pair<Double, Double>> = listOf(
        point(-halfWidth, -halfHeight), point(halfWidth, -halfHeight),
        point(halfWidth, halfHeight), point(-halfWidth, halfHeight),
    )

    fun contains(x: Double, y: Double): Boolean =
        kotlin.math.abs(localX(x, y)) <= halfWidth + EPSILON &&
                kotlin.math.abs(localY(x, y)) <= halfHeight + EPSILON

    fun contains(other: RotatedRect): Boolean =
        other.width > 0 && other.height > 0 && other.corners().all { (x, y) -> contains(x, y) }

    fun containsPixel(x: Int, y: Int): Boolean {
        val u = localX(x + 0.5, y + 0.5)
        val v = localY(x + 0.5, y + 0.5)
        return u >= -halfWidth - EPSILON && u < halfWidth - EPSILON &&
                v >= -halfHeight - EPSILON && v < halfHeight - EPSILON
    }

    fun enclosingPixels(): PixelRect {
        val dx = halfWidth * kotlin.math.abs(cos) + halfHeight * kotlin.math.abs(sin)
        val dy = halfWidth * kotlin.math.abs(sin) + halfHeight * kotlin.math.abs(cos)
        return PixelRect(
            floor(centerX - dx + EPSILON).toInt(), floor(centerY - dy + EPSILON).toInt(),
            ceil(centerX + dx - EPSILON).toInt(), ceil(centerY + dy - EPSILON).toInt(),
        )
    }

    fun roundedPixels(): PixelRect = PixelRect(
        (centerX - halfWidth).roundToInt(), (centerY - halfHeight).roundToInt(),
        (centerX + halfWidth).roundToInt(), (centerY + halfHeight).roundToInt(), angleDegrees,
    )

    fun intersectsSegment(start: PixelPoint, end: PixelPoint): Boolean {
        val x = localX(start.x.toDouble(), start.y.toDouble())
        val y = localY(start.x.toDouble(), start.y.toDouble())
        val endX = localX(end.x.toDouble(), end.y.toDouble())
        val endY = localY(end.x.toDouble(), end.y.toDouble())
        if (maxOf(x, endX) < -halfWidth || minOf(x, endX) > halfWidth ||
            maxOf(y, endY) < -halfHeight || minOf(y, endY) > halfHeight
        ) return false

        fun side(u: Double, v: Double) = (endX - x) * (v - y) - (endY - y) * (u - x)
        val corners = doubleArrayOf(
            side(-halfWidth, -halfHeight), side(halfWidth, -halfHeight),
            side(halfWidth, halfHeight), side(-halfWidth, halfHeight),
        )
        return corners.min() <= EPSILON && corners.max() >= -EPSILON
    }

    private companion object {
        const val EPSILON = 1e-8
    }
}
