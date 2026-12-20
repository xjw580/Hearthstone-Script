package club.xiaojiawei.hs.common.input

import club.xiaojiawei.hs.common.geometry.LayoutPixel
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 以整条路径的弧长为进度，按最小加加速度曲线安排移动时刻。
 * @author 肖嘉威
 * @date 2026/12/20 20:19
 */
internal class InputMotionPlanner(
    private val profile: InputProfile,
    private val timing: InputTimingModel,
    private val random: Random,
) {
    data class Frame(val micros: Int, val point: LayoutPixel, val waypoint: Boolean)

    fun move(
        start: PixelPoint, target: ProjectedInput, waypoints: List<PixelPoint>,
        width: Int, height: Int, constrained: Boolean,
    ): List<Frame> {
        require(waypoints.size <= 32)
        val path = buildList<LayoutPixel> {
            fun append(point: PixelPoint) {
                require(point.x in 0 until width && point.y in 0 until height) { "移动位置超出输入区域" }
                val p = LayoutPixel(point.x.toDouble(), point.y.toDouble())
                if (lastOrNull() != p) add(p)
            }
            append(start)
            waypoints.forEach(::append)
            append(target.point)
        }
        if (path.size == 1) return emptyList()
        val curve = arrayListOf(path.first())
        val distances = arrayListOf(0.0)
        val stops = mutableListOf<Int>()
        for (i in 0 until path.lastIndex) {
            val a = path[i]
            val b = path[i + 1]
            val delta = b - a
            val distance = delta.length()
            val bend = if (constrained || distance < 12) 0.0 else random.nextDouble() * 0.18 - 0.09
            val normal = LayoutPixel(-delta.y, delta.x) * bend
            val reach = distance * (0.24 + 0.12 * random.nextDouble())
            fun tangent(j: Int): LayoutPixel {
                val before = (path[j] - path[j - 1]).unit()
                val after = (path[j + 1] - path[j]).unit()
                return (before + after).unit() * minOf(
                    reach, path[j].distance(path[j - 1]) * 0.35,
                    path[j].distance(path[j + 1]) * 0.35
                )
            }

            val u = if (constrained || i == 0) delta.unit() * reach + normal else tangent(i)
            val v = if (constrained || i + 1 == path.lastIndex) delta.unit() * reach + normal * 0.6 else tangent(i + 1)
            fun limit(p: LayoutPixel) = LayoutPixel(
                p.x.coerceIn(0.0, width - 1.0), p.y.coerceIn(0.0, height - 1.0),
            )

            val first = limit(a + u)
            val second = limit(b - v)
            for (step in 1..32) {
                val t = step / 32.0
                val s = 1 - t
                val p = a * (s * s * s) + first * (3 * s * s * t) + second * (3 * s * t * t) + b * (t * t * t)
                val length = p.distance(curve.last())
                if (length > 0) {
                    curve += p
                    distances += distances.last() + length
                }
            }
            stops += curve.lastIndex
        }
        val total = distances.last()
        val direction = (path.last() - path[path.lastIndex - 1]).unit()
        val targetWidth = target.widthAlong(direction) ?: minOf(width, height) * 0.065
        val duration = timing.movementMillis(total, targetWidth.coerceAtLeast(1.0)) * 1000
        val interval = if (profile.device == InputDeviceEnum.TOUCH) 8000 else 6000
        val result = mutableListOf<Frame>()
        var index = 1
        var lastStop = 0
        for ((i, waypoint) in stops.withIndex()) {
            val offset = (duration * timeAt(distances[waypoint] / total)).roundToInt()
                .coerceIn(lastStop + 1, duration - stops.lastIndex + i)
            result += Frame(offset, curve[waypoint], true)
            lastStop = offset
        }
        for (time in interval until duration step interval) {
            val distance = total * progress(time.toDouble() / duration)
            while (index < curve.lastIndex && distances[index] < distance) index++
            if (stops.indices.any { abs(result[it].micros - time) < interval / 3 }) continue
            val fraction = (distance - distances[index - 1]) / (distances[index] - distances[index - 1])
            val point = curve[index - 1] + (curve[index] - curve[index - 1]) * fraction
            result += Frame(time, point, false)
        }
        return result.sortedBy { it.micros }
    }

    private fun ProjectedInput.widthAlong(direction: LayoutPixel): Double? {
        val rect = bounds?.rotatedRect() ?: return null
        val x = rect.localX(rect.centerX + direction.x, rect.centerY + direction.y)
        val y = rect.localY(rect.centerX + direction.x, rect.centerY + direction.y)
        return abs(x) * rect.width + abs(y) * rect.height
    }

    private fun progress(t: Double) = t * t * t * (10 + t * (6 * t - 15))

    private fun timeAt(fraction: Double): Double {
        if (fraction >= 1.0) return 1.0
        var low = 0.0
        var high = 1.0
        repeat(24) {
            val mid = (low + high) / 2
            if (progress(mid) < fraction) low = mid else high = mid
        }
        return (low + high) / 2
    }

    private fun LayoutPixel.length() = hypot(x, y)
    private fun LayoutPixel.distance(other: LayoutPixel) = (other - this).length()
    private fun LayoutPixel.unit() = length().let { if (it == 0.0) this else this * (1 / it) }
    private operator fun LayoutPixel.times(scale: Double) = LayoutPixel(x * scale, y * scale)
    private operator fun LayoutPixel.plus(p: LayoutPixel) = LayoutPixel(x + p.x, y + p.y)
    private operator fun LayoutPixel.minus(p: LayoutPixel) = LayoutPixel(x - p.x, y - p.y)
}
