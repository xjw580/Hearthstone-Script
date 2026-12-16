package club.xiaojiawei.hs.common.vision

import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.RelativeRect
import kotlin.math.sqrt

/**
 * 结果模板的锚点定位和匹配。
 * @author 肖嘉威
 * @date 2026/11/26 14:35
 */
object AndroidTemplateMatcher {
    data class Point(val x: Int, val y: Int)

    data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top

        fun contains(other: Rect): Boolean = other.left >= left && other.top >= top &&
                other.right <= right && other.bottom <= bottom && other.width > 0 && other.height > 0
    }

    /**
     * [bounds] 是可读区域在原始全屏截图中的位置，右边和下边不含边界像素。
     * [readPixels] 接收全屏像素坐标并按行返回 ARGB 像素。
     */
    class Frame(val bounds: Rect, val displayHeight: Int, internal val readPixels: (Rect) -> IntArray) {
        init {
            require(bounds.left >= 0 && bounds.top >= 0 && bounds.width > 0 && bounds.height > 0 &&
                    displayHeight >= bounds.bottom) { "安卓模板画面范围无效" }
        }
    }

    /**
     * 将以内容区中心为原点的归一化矩形转换为全屏像素矩形。
     */
    fun contentRegion(content: Rect, left: Double, top: Double, right: Double, bottom: Double): Rect {
        val transform = CoordinateTransform.content(PixelRect(content.left, content.top, content.right, content.bottom))
        val rect = transform.pixelRect(RelativeRect(left, top, right, bottom))
        return Rect(rect.left, rect.top, rect.right, rect.bottom)
    }

    /**
     * 返回搜索区域内的最高匹配分数。传入 [point] 时，将模板从 [anchor] 平移至该点。
     */
    fun score(
        frame: Frame,
        region: Rect,
        templates: HstmTemplates,
        anchor: Point? = null,
        point: Point? = null,
    ): Double = evaluate(frame, region, templates, anchor, point, threshold = null)

    /**
     * 判断区域是否达到 [threshold]，允许在取得足够证据后结束搜索。
     */
    fun matches(
        frame: Frame,
        region: Rect,
        templates: HstmTemplates,
        threshold: Double,
        anchor: Point? = null,
        point: Point? = null,
    ): Boolean {
        require(threshold in 0.0..1.0) { "模板阈值无效" }
        return evaluate(frame, region, templates, anchor, point, threshold) >= threshold
    }

    private fun evaluate(
        frame: Frame,
        region: Rect,
        templates: HstmTemplates,
        anchor: Point?,
        point: Point?,
        threshold: Double?,
    ): Double {
        val offset = point?.let {
            checkNotNull(anchor) { "结果模板缺少控件锚点" }
            Point(it.x - anchor.x, it.y - anchor.y)
        } ?: Point(0, 0)
        var best = -1.0
        for (sample in templates.samples) {
            val pad = (PADDING * frame.displayHeight.toDouble() / sample.referenceHeight).toInt().coerceAtLeast(1)
            val bounds = Rect(
                region.left + offset.x - pad, region.top + offset.y - pad,
                region.right + offset.x + pad, region.bottom + offset.y + pad,
            )
            val width = sample.width + 2 * PADDING
            val height = sample.height + 2 * PADDING
            val gray = scale(readGray(frame, bounds), bounds.width, bounds.height, width, height)
            best = maxOf(best, bestWindow(gray, width, sample, threshold))
            if (threshold != null && best >= threshold) return best
        }
        return best
    }

    private fun readGray(frame: Frame, rect: Rect): DoubleArray {
        check(frame.bounds.contains(rect)) { "画面无法容纳安卓模板及搜索边距" }
        val pixels = frame.readPixels(rect)
        check(pixels.size.toLong() == rect.width.toLong() * rect.height) { "安卓模板采样像素数与区域不符" }
        return DoubleArray(pixels.size) { index ->
            val color = pixels[index]
            0.299 * (color shr 16 and 255) + 0.587 * (color shr 8 and 255) + 0.114 * (color and 255)
        }
    }

    private fun scale(gray: DoubleArray, width: Int, height: Int, targetWidth: Int, targetHeight: Int): DoubleArray {
        if (width == targetWidth && height == targetHeight) return gray
        fun positions(sourceSize: Int, targetSize: Int) = DoubleArray(targetSize) { index ->
            ((index + 0.5) * sourceSize / targetSize - 0.5).coerceIn(0.0, sourceSize - 1.0)
        }
        val xs = positions(width, targetWidth)
        val ys = positions(height, targetHeight)
        return DoubleArray(targetWidth * targetHeight) { index ->
            val x = xs[index % targetWidth]
            val y = ys[index / targetWidth]
            val left = x.toInt()
            val top = y.toInt()
            val right = (left + 1).coerceAtMost(width - 1)
            val bottom = (top + 1).coerceAtMost(height - 1)
            val xFraction = x - left
            val yFraction = y - top
            val upper = gray[top * width + left] * (1 - xFraction) + gray[top * width + right] * xFraction
            val lower = gray[bottom * width + left] * (1 - xFraction) + gray[bottom * width + right] * xFraction
            upper * (1 - yFraction) + lower * yFraction
        }
    }

    private fun bestWindow(gray: DoubleArray, width: Int, sample: HstmTemplates.Sample, threshold: Double?): Double {
        var best = -1.0
        for (dy in 0..2 * PADDING) for (dx in 0..2 * PADDING) {
            var sum = 0.0
            var squares = 0.0
            var product = 0.0
            var templateIndex = 0
            for (y in 0 until sample.height) {
                var pixelIndex = (y + dy) * width + dx
                repeat(sample.width) {
                    val value = gray[pixelIndex++]
                    sum += value
                    squares += value * value
                    product += value * sample.centered[templateIndex++]
                }
            }
            val count = sample.centered.size
            val variance = squares - sum * sum / count
            if (variance / count >= 1.0) {
                val score = (product / sqrt(sample.energy * variance)).coerceIn(-1.0, 1.0)
                best = maxOf(best, score)
                if (threshold != null && best >= threshold) return best
            }
        }
        return best
    }

    private const val PADDING = 6
}
