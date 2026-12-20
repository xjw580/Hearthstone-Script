package club.xiaojiawei.hs.common.geometry

/**
 * 从候选区域选择视觉检测位置。
 * @author 肖嘉威
 * @date 2026/11/30 19:45
 */
object DetectionArea {
    fun point(areas: List<PixelRect>, bounds: PixelRect, source: PixelPoint, target: PixelRect): PixelPoint? =
        path(areas, bounds, source, target)?.last()

    fun path(
        areas: List<PixelRect>, bounds: PixelRect, source: PixelPoint, target: PixelRect, handLiftY: Int? = null,
    ): List<PixelPoint>? {
        if (handLiftY != null && handLiftY >= source.y) return null
        val valid = areas.filter(bounds::contains)
        val sampled = valid.map { area ->
            ProjectedInput(area.midpoint(), area).sampleDrag(bounds.right, bounds.bottom).point
        }
        return route(sampled, source, target, handLiftY)
            ?: route(valid.map(PixelRect::midpoint), source, target, handLiftY)
    }

    private fun route(
        points: List<PixelPoint>, source: PixelPoint, target: PixelRect, handLiftY: Int?,
    ): List<PixelPoint>? {
        val candidates = points
            .filter { it != source && !target.containsPoint(it) }
            .sortedBy {
                val dx = it.x.toLong() - source.x
                val dy = it.y.toLong() - source.y
                dx * dx + dy * dy
            }
        val lift = handLiftY?.let { height ->
            val preferred = PixelPoint(source.x, height)
            if (target.containsPoint(source) || !target.intersectsSegment(source, preferred)) preferred
            else {
                val bottom = target.enclosingPixels().bottom
                if (bottom >= source.y - 1) null else PixelPoint(source.x, bottom + (source.y - bottom) / 2)
            }
        }
        val start = lift ?: source
        val prefix = listOfNotNull(lift)
        val leavingTarget = handLiftY != null && target.containsPoint(start)
        candidates.firstOrNull { leavingTarget || !target.intersectsSegment(start, it) }?.let { end ->
            return if (lift == end) prefix else prefix + end
        }
        return candidates.firstNotNullOfOrNull { end ->
            listOf(PixelPoint(start.x, end.y), PixelPoint(end.x, start.y)).firstOrNull { corner ->
                !target.intersectsSegment(start, corner) && !target.intersectsSegment(corner, end)
            }?.let { prefix + it + end }
        }
    }

    fun handLiftY(sourceY: Int, boardCenterY: Int): Int = boardCenterY + (sourceY - boardCenterY) / 2
}
