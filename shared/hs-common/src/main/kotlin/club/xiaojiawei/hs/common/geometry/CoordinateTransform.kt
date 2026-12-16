package club.xiaojiawei.hs.common.geometry

import com.fasterxml.jackson.annotation.JsonInclude
import kotlin.math.roundToInt

/**
 * 游戏坐标与像素坐标之间的换算。
 * @author 肖嘉威
 * @date 2026/11/26 17:22
 */
data class CoordinateTransform(
    val originX: Double,
    val originY: Double,
    val scaleX: Double,
    val scaleY: Double,
) {
    init {
        require(originX.isFinite() && originY.isFinite()) { "坐标原点无效" }
        require(scaleX.isFinite() && scaleX > 0 && scaleY.isFinite() && scaleY > 0) { "坐标尺度无效" }
    }

    fun x(relativeX: Double): Double = originX + relativeX * scaleX

    fun y(relativeY: Double): Double = originY + relativeY * scaleY

    fun inverseX(pixelX: Double): Double = (pixelX - originX) / scaleX

    fun inverseY(pixelY: Double): Double = (pixelY - originY) / scaleY

    fun pixelRect(rect: RelativeRect): PixelRect = PixelRect(
        x(rect.left).roundToInt(), y(rect.top).roundToInt(),
        x(rect.right).roundToInt(), y(rect.bottom).roundToInt(),
        rect.angleDegrees,
    )

    fun rotatedRect(rect: RelativeRect): RotatedRect = RotatedRect(
        x((rect.left + rect.right) / 2), y((rect.top + rect.bottom) / 2),
        (rect.right - rect.left) * scaleX, (rect.bottom - rect.top) * scaleY, rect.angleDegrees,
    )

    fun convert(rect: RelativeRect, target: CoordinateTransform): RelativeRect {
        if (this == target) return rect
        return RelativeRect(
            target.inverseX(x(rect.left)), target.inverseY(y(rect.top)),
            target.inverseX(x(rect.right)), target.inverseY(y(rect.bottom)),
            rect.angleDegrees,
        )
    }

    fun normalize(rect: PixelRect): RelativeRect = RelativeRect(
        inverseX(rect.left.toDouble()), inverseY(rect.top.toDouble()),
        inverseX(rect.right.toDouble()), inverseY(rect.bottom.toDouble()),
        rect.angleDegrees,
    )

    fun normalize(rect: RotatedRect): RelativeRect = RelativeRect(
        inverseX(rect.centerX - rect.width / 2), inverseY(rect.centerY - rect.height / 2),
        inverseX(rect.centerX + rect.width / 2), inverseY(rect.centerY + rect.height / 2),
        rect.angleDegrees,
    )

    companion object {
        fun viewport(width: Int, height: Int): CoordinateTransform = content(PixelRect(0, 0, width, height))

        fun content(rect: PixelRect): CoordinateTransform = CoordinateTransform(
            rect.left + rect.width / 2.0, rect.top + rect.height / 2.0,
            rect.width.toDouble(), rect.height.toDouble(),
        )

        fun bottomRight(width: Int, height: Int): CoordinateTransform =
            CoordinateTransform(width.toDouble(), height.toDouble(), height.toDouble(), height.toDouble())
    }
}

data class PixelPoint(val x: Int, val y: Int)

/**
 * 右边界和下边界不含边界像素。点和线也可用于表示输入目标。
 */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int, val angleDegrees: Double = 0.0) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun rotatedRect(): RotatedRect =
        RotatedRect(left + width / 2.0, top + height / 2.0, width.toDouble(), height.toDouble(), angleDegrees)

    fun enclosingPixels(): PixelRect = if (angleDegrees == 0.0) this else rotatedRect().enclosingPixels()

    fun contains(other: PixelRect): Boolean =
        if (angleDegrees == 0.0 && other.angleDegrees == 0.0) {
            other.width > 0 && other.height > 0 &&
                    other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom
        } else rotatedRect().contains(other.rotatedRect())

    fun containsPoint(point: PixelPoint): Boolean =
        if (angleDegrees == 0.0) point.x in left..right && point.y in top..bottom
        else rotatedRect().contains(point.x.toDouble(), point.y.toDouble())

    fun midpoint(): PixelPoint = PixelPoint(left + width / 2, top + height / 2)

    fun intersectsSegment(start: PixelPoint, end: PixelPoint): Boolean {
        if (angleDegrees != 0.0) return rotatedRect().intersectsSegment(start, end)
        if (maxOf(start.x, end.x) < left || minOf(start.x, end.x) > right ||
            maxOf(start.y, end.y) < top || minOf(start.y, end.y) > bottom
        ) return false

        // 包围盒重叠后，判断矩形的四角是否全在线段所在直线的同一侧。
        val dx = end.x.toLong() - start.x
        val dy = end.y.toLong() - start.y
        fun side(x: Int, y: Int) = dx * (y.toLong() - start.y) - dy * (x.toLong() - start.x)
        val corners = longArrayOf(side(left, top), side(right, top), side(left, bottom), side(right, bottom))
        return corners.min() <= 0 && corners.max() >= 0
    }

    fun translated(dx: Int, dy: Int): PixelRect = PixelRect(left + dx, top + dy, right + dx, bottom + dy, angleDegrees)
}

data class RelativeRect(
    val left: Double, val top: Double, val right: Double, val bottom: Double,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val angleDegrees: Double = 0.0,
)

enum class VisualLayoutEnum {
    LARGE_SCREEN,
    PHONE,
}
