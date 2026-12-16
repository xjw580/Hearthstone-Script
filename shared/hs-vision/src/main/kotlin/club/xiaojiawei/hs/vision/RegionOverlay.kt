package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.PixelRect
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 管理控件框和视觉识别框的显示时长与透明度。
 * @author 肖嘉威
 * @date 2026/12/4 23:51
 */
class RegionOverlay<T>(private val lock: Any, private val redraw: () -> Unit) {
    data class Region<T>(val bounds: T, val visual: Boolean, val alpha: Float)

    private val controls = linkedMapOf<T, Long>()
    private val visuals = linkedMapOf<T, Long>()
    private var timer: ScheduledFuture<*>? = null

    var frame: List<Region<T>> = emptyList()
        private set

    fun show(bounds: List<T>, visual: Boolean) = synchronized(lock) {
        val regions = if (visual) visuals else controls
        val now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
        val fadeStart = now + if (visual) VISUAL_HOLD_MS else CONTROL_HOLD_MS
        for (rect in bounds) {
            regions.remove(rect)
            regions[rect] = fadeStart
            if (regions.size > MAX_PER_TYPE) regions.remove(regions.keys.first())
        }
        update(now)
    }

    fun clear(control: Boolean, visual: Boolean) = synchronized(lock) {
        if (control) controls.clear()
        if (visual) visuals.clear()
        update(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
    }

    private fun update(now: Long) {
        val nextFrame = ArrayList<Region<T>>(controls.size + visuals.size)
        var delay = Long.MAX_VALUE
        fun collect(regions: MutableMap<T, Long>, visual: Boolean) {
            val iterator = regions.iterator()
            while (iterator.hasNext()) {
                val (bounds, fadeStart) = iterator.next()
                val remaining = fadeStart + FADE_MS - now
                if (remaining <= 0) {
                    iterator.remove()
                    continue
                }
                val alpha = remaining.coerceAtMost(FADE_MS).toFloat() / FADE_MS
                nextFrame.add(Region(bounds, visual, alpha))
                val next = if (now < fadeStart) fadeStart - now else minOf(FRAME_MS, remaining)
                delay = minOf(delay, next)
            }
        }
        collect(controls, false)
        collect(visuals, true)
        timer?.cancel(false)
        timer = if (nextFrame.isEmpty()) null else scheduler.schedule({
            synchronized(lock) { update(TimeUnit.NANOSECONDS.toMillis(System.nanoTime())) }
        }, delay, TimeUnit.MILLISECONDS)
        if (nextFrame != frame) {
            frame = nextFrame
            redraw()
        }
    }

    private companion object {
        const val MAX_PER_TYPE = 3
        const val VISUAL_HOLD_MS = 1000L
        const val CONTROL_HOLD_MS = 1500L
        const val FADE_MS = 200L
        const val FRAME_MS = 16L
        val scheduler = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "RegionOverlay").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

/**
 * 将斜边转换为矩形绘制接口可填充的连续像素段。
 */
fun PixelRect.outlineRuns(): List<PixelRect> {
    if (width <= 0 || height <= 0) return emptyList()
    val projection = rotatedRect()
    val bounds = projection.enclosingPixels()
    val corners = projection.corners()
    return buildList {
        corners.forEachIndexed { index, (x, y) ->
            val (endX, endY) = corners[(index + 1) % corners.size]
            val horizontal = abs(endX - x) >= abs(endY - y)
            val startMajor = if (horizontal) x else y
            val startMinor = if (horizontal) y else x
            val endMajor = if (horizontal) endX else endY
            val endMinor = if (horizontal) endY else endX
            val majorMin = if (horizontal) bounds.left else bounds.top
            val majorMax = (if (horizontal) bounds.right else bounds.bottom) - 1
            val minorMin = if (horizontal) bounds.top else bounds.left
            val minorEnd = if (horizontal) bounds.bottom else bounds.right
            val thickness = minOf(2, minorEnd - minorMin)
            val low = minOf(startMajor, endMajor)
            val high = maxOf(startMajor, endMajor)
            val first = floor(low).toInt().coerceIn(majorMin, majorMax)
            val last = floor(high).toInt().coerceIn(majorMin, majorMax)
            val slope = if (endMajor == startMajor) 0.0 else (endMinor - startMinor) / (endMajor - startMajor)
            fun minor(major: Int): Int {
                // 在像素中心采样，端点处只取线段内的位置，描边贴边时向外接框内收。
                val center = (major + 0.5).coerceIn(low, high)
                val edge = startMinor + (center - startMajor) * slope
                return (edge.roundToInt() - 1).coerceIn(minorMin, minorEnd - thickness)
            }

            fun run(from: Int, to: Int, at: Int) = if (horizontal) PixelRect(from, at, to + 1, at + thickness)
            else PixelRect(at, from, at + thickness, to + 1)

            var start = first
            var previous = minor(first)
            for (major in first + 1..last) {
                val next = minor(major)
                if (next == previous) continue
                add(run(start, major - 1, previous))
                start = major
                previous = next
            }
            add(run(start, last, previous))
        }
    }
}
