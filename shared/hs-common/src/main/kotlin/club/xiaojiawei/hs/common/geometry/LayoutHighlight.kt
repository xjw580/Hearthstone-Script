package club.xiaojiawei.hs.common.geometry

import kotlin.math.sqrt

/**
 * 根据场上模型和发光平面计算轮廓外的有效采样带。
 * @author 肖嘉威
 * @date 2026/12/12 15:32
 */
internal object LayoutHighlight {
    fun bands(
        vertices: List<LayoutVector>, plane: LayoutTransform, corners: List<LayoutVector>,
        renderSize: Double, clipSize: Double, mask: List<LayoutVector>, innerHalf: Boolean = false,
    ): List<List<LayoutVector>> {
        val inverse = plane.inverse() ?: return emptyList()
        if (corners.size != 3) return emptyList()
        val height = plane.direction(corners[2] - corners[0])
        val ortho = sqrt(height.dot(height)) / 2
        if (ortho <= 0.25 * renderSize || renderSize <= 0 || clipSize <= 0) return emptyList()

        // HighlightRender 在单位根缩放下用不同正交半高绘制亮层和裁切层。
        // 以亮层到裁切层的距离取外侧亮带，边界不越过外圈暗层。
        val core = ortho / (ortho - 0.01 * renderSize)
        val clip = ortho / (ortho + 0.1 * clipSize)
        val rim = minOf(2 * core - clip, ortho / (ortho - 0.2 * renderSize))
        val outer = if (innerHalf) (core + rim) / 2 else rim
        val middle = (core + outer) / 2
        val hull = LayoutProjection.hull(vertices.map {
            val point = inverse.point(it)
            LayoutPixel(point.x, point.z)
        })
        val visible = LayoutProjection.hull(mask.map { LayoutPixel(it.x, it.z) })
        if (visible.size < 3) return emptyList()
        fun point(p: LayoutPixel, scale: Double) = LayoutVector(p.x * scale, corners[0].y, p.y * scale)
        return hull.indices.mapNotNull { i ->
            val start = hull[i]
            val end = hull[(i + 1) % hull.size]
            // 沿亮边方向同时裁切内外两条边，避免采到顶点色已经衰减的下沿。
            var from = 0.0
            var to = 1.0
            for (j in visible.indices) {
                val a = visible[j]
                val b = visible[(j + 1) % visible.size]
                fun distance(p: LayoutPixel, scale: Double) = a.turn(b, LayoutPixel(p.x * scale, p.y * scale))
                val first = minOf(distance(start, core), distance(start, outer))
                val last = minOf(distance(end, core), distance(end, outer))
                if (first < 0 && last < 0) return@mapNotNull null
                if (first < 0) from = maxOf(from, first / (first - last))
                if (last < 0) to = minOf(to, first / (first - last))
                if (from >= to) return@mapNotNull null
            }
            fun at(t: Double) = LayoutPixel(start.x + (end.x - start.x) * t, start.y + (end.y - start.y) * t)
            val left = at(from)
            listOf(point(left, middle), point(at(to), middle), point(left, core))
        }
    }
}
