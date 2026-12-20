package club.xiaojiawei.hs.common.geometry

import kotlin.math.ceil
import kotlin.math.floor

/**
 * 视口内未被前景手牌遮挡的牌面及其内接操作框。
 * @author 肖嘉威
 * @date 2026/12/12 22:05
 */
class HandVisibility internal constructor(
    val face: LayoutPolygon,
    axes: RotatedRect,
    foreground: List<LayoutPolygon>,
    hits: List<LayoutPolygon>,
    blockers: List<LayoutPolygon>,
    private val firstHit: (PixelPoint) -> Boolean,
) {
    val occluders = foreground.filter(face::intersects)
    internal val inputBlockers = blockers.filter(face::intersects)
    val bounds: PixelRect?
    val clickPoint: PixelPoint?

    init {
        val visible = visibleBounds(axes)
        val input = locateInput(axes, visible, hits)
        bounds = input?.bounds ?: visible
        clickPoint = input?.point
    }

    fun contains(x: Double, y: Double): Boolean {
        val point = LayoutPixel(x, y)
        return face.contains(point) && occluders.none { it.contains(point) }
    }

    internal fun accepts(point: PixelPoint): Boolean = firstHit(point) && contains(point.x + 0.5, point.y + 0.5)

    private fun PixelRect.containsHit(hit: PixelPoint) =
        containsPoint(hit) && rotatedRect().containsPixel(hit.x, hit.y)

    private fun locateInput(
        axes: RotatedRect, visible: PixelRect?, hits: List<LayoutPolygon>,
    ): ProjectedInput? {
        if (hits.isEmpty()) return null
        fun locate(point: PixelPoint): ProjectedInput? {
            if (!accepts(point)) return null
            val rect = visible?.takeIf { it.containsHit(point) } ?: visibleBounds(axes, point) ?: return null
            return ProjectedInput(point, rect)
        }
        visible?.midpoint()?.let(::locate)?.let { return it }
        val covered = occluders + inputBlockers
        val area = face.inscribedBounds(hits, covered) ?: return null
        // 旋转取整后靠近遮挡边界的中心可能落在框外。从中心向外找同时落在框内和碰撞体内的像素。
        val center = area.midpoint()
        for (radius in 0..maxOf(area.width, area.height) / 2) {
            val left = maxOf(area.left, center.x - radius)
            val right = minOf(area.right - 1, center.x + radius)
            for (y in maxOf(area.top, center.y - radius)..minOf(area.bottom - 1, center.y + radius)) {
                for (x in left..right) {
                    if (maxOf(kotlin.math.abs(x - center.x), kotlin.math.abs(y - center.y)) != radius) continue
                    locate(PixelPoint(x, y))?.let { return it }
                }
            }
        }
        return null
    }

    private fun visibleBounds(axes: RotatedRect, hit: PixelPoint? = null): PixelRect? {
        fun local(shape: LayoutPolygon) = LayoutPolygon(shape.points.map {
            LayoutPixel(axes.localX(it.x, it.y), axes.localY(it.x, it.y))
        })
        val surface = local(face)
        val anchor = hit?.let {
            LayoutPixel(axes.localX(it.x + 0.5, it.y + 0.5), axes.localY(it.x + 0.5, it.y + 0.5))
        }
        val rect = surface.inscribedBounds(listOf(surface), occluders.map(::local), anchor) ?: return null
        // 回到屏幕并取整后，四角和边线仍须在牌面内，且不能碰到前景牌。
        val cx = rect.left + rect.width / 2.0
        val cy = rect.top + rect.height / 2.0
        val steps = maxOf(rect.width, rect.height)
        for (step in steps downTo 1) {
            val scale = step.toDouble() / steps
            val (x, y) = axes.point(
                cx + ((anchor?.x ?: cx) - cx) * (1 - scale * scale),
                cy + ((anchor?.y ?: cy) - cy) * (1 - scale * scale),
            )
            val candidate = RotatedRect(
                x, y, rect.width * scale, rect.height * scale, axes.angleDegrees,
            ).roundedPixels()
            if (candidate.width < 1 || candidate.height < 1) continue
            if (hit != null && !candidate.containsHit(hit)) continue
            val corners = candidate.rotatedRect().corners().map { (px, py) -> LayoutPixel(px, py) }
            if (corners.all(face::contains) && occluders.none(LayoutPolygon(corners)::intersects)) return candidate
        }
        return null
    }

    // 在牌面局部坐标系扫描可见段，按列累计连续高度，用单调栈求最大内接矩形。
    private fun LayoutPolygon.inscribedBounds(
        hits: List<LayoutPolygon>, covered: List<LayoutPolygon>, anchor: LayoutPixel? = null,
    ): PixelRect? {
        val area = bounds
        val row = BooleanArray(area.width)
        val heights = IntArray(area.width + 1)
        val stack = IntArray(area.width + 1)
        var result: PixelRect? = null
        var maxArea = 0
        for (y in area.top until area.bottom) {
            row.fill(false)
            val span = span(y)
            if (span != null) {
                fun paint(polygon: LayoutPolygon, value: Boolean) {
                    val range = polygon.span(y) ?: return
                    val left = maxOf(span.first, range.first)
                    val right = minOf(span.last, range.last)
                    if (left <= right) row.fill(value, left - area.left, right + 1 - area.left)
                }
                hits.forEach { paint(it, true) }
                covered.forEach { paint(it, false) }
            }
            var size = 0
            for (i in heights.indices) {
                heights[i] = if (i < row.size && row[i]) heights[i] + 1 else 0
                while (size > 0 && heights[stack[size - 1]] > heights[i]) {
                    val height = heights[stack[--size]]
                    val start = if (size == 0) 0 else stack[size - 1] + 1
                    val pixels = height * (i - start)
                    if (pixels > maxArea) {
                        if (anchor != null && (anchor.x < area.left + start || anchor.x > area.left + i ||
                                    anchor.y < y + 1 - height || anchor.y > y + 1)
                        ) continue
                        maxArea = pixels
                        result = PixelRect(area.left + start, y + 1 - height, area.left + i, y + 1)
                    }
                }
                stack[size++] = i
            }
        }
        return result
    }

    private fun LayoutPolygon.span(row: Int): IntRange? {
        if (row < bounds.top || row >= bounds.bottom) return null
        val y = row + 0.5
        var left = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var previous = points.last()
        for (point in points) {
            if ((previous.y > y) != (point.y > y)) {
                val x = previous.x + (point.x - previous.x) * (y - previous.y) / (point.y - previous.y)
                left = minOf(left, x)
                right = maxOf(right, x)
            }
            previous = point
        }
        if (left > right) return null
        return ceil(left - 0.5).toInt()..floor(right - 0.5).toInt()
    }
}
