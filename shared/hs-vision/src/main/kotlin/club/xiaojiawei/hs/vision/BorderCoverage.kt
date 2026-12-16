package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.PixelRect
import java.util.*

/**
 * 在已定位的边框采样区计算 HSV 颜色覆盖率。
 * @author 肖嘉威
 * @date 2026/11/26 15:36
 */
object BorderCoverage {
    fun <T> signals(coverage: Map<T, Double>, colors: Map<T, BorderColor>): Set<T> =
        coverage.filter { (signal, value) -> value >= colors.getValue(signal).minCoverage }.keys

    fun <T> measure(
        bounds: List<PixelRect>, colors: Map<T, BorderColor>, pixel: (Int, Int) -> Int,
    ): Map<T, Double> {
        if (colors.isEmpty()) return emptyMap()
        val entries = colors.entries.toList()
        val counts = IntArray(entries.size)
        val enclosing = bounds.map(PixelRect::enclosingPixels)
        val area = if (bounds.size > 1) enclosing.reduce { union, rect ->
            PixelRect(
                minOf(union.left, rect.left), minOf(union.top, rect.top),
                maxOf(union.right, rect.right), maxOf(union.bottom, rect.bottom),
            )
        } else null
        val visited = area?.let { BitSet(it.width * it.height) }
        var total = 0
        val hsv = FloatArray(3)
        for ((index, region) in bounds.withIndex()) {
            val rect = enclosing[index]
            val geometry = region.takeIf { it.angleDegrees != 0.0 }?.rotatedRect()
            for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) {
                if (geometry != null && !geometry.containsPixel(x, y)) continue
                if (visited != null) {
                    val offset = (y - area.top) * area.width + x - area.left
                    if (visited[offset]) continue
                    visited.set(offset)
                }
                total++
                val rgb = pixel(x, y)
                toHsv(rgb, hsv)
                val hue = hsv[0].toDouble() * 360
                for (i in entries.indices) {
                    val color = entries[i].value
                    val inHue = if (color.hueMin <= color.hueMax) hue in color.hueMin..color.hueMax
                    else hue >= color.hueMin || hue <= color.hueMax
                    if (inHue && hsv[1].toDouble() in color.saturationMin..color.saturationMax &&
                        hsv[2].toDouble() in color.valueMin..color.valueMax
                    ) counts[i]++
                }
            }
        }
        require(total > 0) { "采样区域没有有效像素" }
        return entries.indices.associate { i ->
            entries[i].key to counts[i].toDouble() / total
        }
    }

    private fun toHsv(rgb: Int, hsv: FloatArray) {
        val red = rgb shr 16 and 255
        val green = rgb shr 8 and 255
        val blue = rgb and 255
        val maximum = maxOf(red, green, blue)
        val minimum = minOf(red, green, blue)
        val delta = maximum - minimum
        hsv[2] = maximum / 255f
        hsv[1] = if (maximum == 0) 0f else delta.toFloat() / maximum
        if (delta == 0) {
            hsv[0] = 0f
            return
        }
        val redOffset = (maximum - red).toFloat() / delta
        val greenOffset = (maximum - green).toFloat() / delta
        val blueOffset = (maximum - blue).toFloat() / delta
        val hue = when (maximum) {
            red -> blueOffset - greenOffset
            green -> 2f + redOffset - blueOffset
            else -> 4f + greenOffset - redOffset
        } / 6f
        hsv[0] = if (hue < 0f) hue + 1f else hue
    }
}
