package club.xiaojiawei.hs.common.geometry

import java.util.Random
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 在投影碰撞体与可交互表面的交集内选取输入位置。
 * @author 肖嘉威
 * @date 2026/12/20 20:15
 */
internal class InputTargetSampler(
    bounds: PixelRect,
    hits: List<LayoutPolygon>,
    face: LayoutPolygon?,
    blockers: List<LayoutPolygon>,
) {
    private val regions: List<Region>
    val areas: List<LayoutPolygon>

    init {
        val rect = LayoutPolygon(bounds.rotatedRect().corners().map { (x, y) -> LayoutPixel(x, y) })
        val surface = if (face == null) rect else rect.clip(face)
        val preferred = face?.bounds?.midpoint()?.let { LayoutPixel(it.x.toDouble(), it.y.toDouble()) }
        var available =
            if (surface == null) emptyList() else hits.ifEmpty { listOf(rect) }.mapNotNull { it.clip(surface) }
        for (blocker in blockers) {
            available = buildList {
                for (polygon in available) {
                    if (polygon.intersects(blocker)) polygon.clip(blocker, this) else add(polygon)
                }
            }
        }
        regions = available.mapNotNull { overlap ->
            val center = overlap.centroid() ?: return@mapNotNull null
            val safe = LayoutPolygon(overlap.points.map { center.towards(it, 0.8) })
            Region(safe, preferred?.takeIf(safe::contains) ?: center)
        }
        areas = regions.map { it.polygon }
    }

    fun sample(random: Random, drag: Boolean): PixelPoint? {
        if (regions.isEmpty()) return null
        val region = regions.weighted(random) { it.weight }
        return region.sample(random, if (drag) 0.25 else 0.36)
    }

    // 按面积选取三角扇区，沿从中心到边界的线段按截断的二维高斯径向分布取样。
    private class Region(val polygon: LayoutPolygon, private val center: LayoutPixel) {
        private val edges = polygon.points.indices.toList()
        private fun start(i: Int) = polygon.points[i]
        private fun end(i: Int) = polygon.points[(i + 1) % polygon.points.size]
        private fun area(i: Int) = center.turn(start(i), end(i)).coerceAtLeast(0.0)
        val weight = edges.sumOf(::area)

        fun sample(random: Random, sigma: Double): PixelPoint? {
            val i = edges.weighted(random, ::area)
            val boundary = start(i).towards(end(i), random.nextDouble())
            val range = 2 * sigma * sigma
            val radius = sqrt(-range * ln(1 - random.nextDouble() * (1 - exp(-1 / range))))
            val p = center.towards(boundary, radius)
            val pixel = PixelPoint(floor(p.x).toInt(), floor(p.y).toInt())
            return pixel.takeIf { polygon.contains(LayoutPixel(it.x + 0.5, it.y + 0.5)) }
        }
    }
}

private inline fun <T> List<T>.weighted(random: Random, weight: (T) -> Double): T {
    var remaining = random.nextDouble() * sumOf(weight)
    for (item in this) {
        remaining -= weight(item)
        if (remaining < 0) return item
    }
    return last()
}

private fun LayoutPixel.towards(other: LayoutPixel, ratio: Double) =
    LayoutPixel(x + (other.x - x) * ratio, y + (other.y - y) * ratio)

private fun LayoutPolygon.centroid(): LayoutPixel? {
    var area = 0.0
    var x = 0.0
    var y = 0.0
    val origin = points.first()
    for (i in 1 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        val weight = origin.turn(a, b)
        x += (origin.x + a.x + b.x) * weight
        y += (origin.y + a.y + b.y) * weight
        area += weight
    }
    return if (area < 2.0) null else LayoutPixel(x / (3 * area), y / (3 * area))
}

// 每条边只裁剪上一步保留下来的交集。收集各次切下的凸多边形即可得到互不重叠的差集。
private fun LayoutPolygon.clip(mask: LayoutPolygon, outside: MutableList<LayoutPolygon>? = null): LayoutPolygon? {
    var vertices = points
    var a = mask.points.last()
    for (b in mask.points) {
        val clipped = ArrayList<LayoutPixel>(vertices.size + 1)
        val removed = outside?.let { ArrayList<LayoutPixel>(vertices.size + 1) }
        var previous = vertices.last()
        var from = a.turn(b, previous)
        for (vertex in vertices) {
            val to = a.turn(b, vertex)
            if ((from < 0) != (to < 0)) {
                val cross = previous.towards(vertex, from / (from - to))
                clipped += cross
                removed?.add(cross)
            }
            if (to >= 0) clipped += vertex else removed?.add(vertex)
            previous = vertex
            from = to
        }
        if (removed != null && removed.size >= 3) outside.add(LayoutPolygon(removed))
        if (clipped.size < 3) return null
        vertices = clipped
        a = b
    }
    return LayoutPolygon(vertices)
}
