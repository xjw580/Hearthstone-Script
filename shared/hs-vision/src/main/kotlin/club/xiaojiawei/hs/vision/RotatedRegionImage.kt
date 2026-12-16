package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.PixelRect
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * 将截图中的旋转区域采样为方正的图像。
 * @author 肖嘉威
 * @date 2026/12/9 19:31
 */
object RotatedRegionImage {
    fun crop(bounds: PixelRect, region: PixelRect, read: (Rect) -> Mat): Mat {
        require(bounds.contains(region)) { "视觉采样区域超出可读画面" }
        if (region.angleDegrees == 0.0) return read(Rect(region.left, region.top, region.width, region.height))

        val enclosing = region.enclosingPixels()
        val x = maxOf(bounds.left, enclosing.left - 1)
        val y = maxOf(bounds.top, enclosing.top - 1)
        val input = read(
            Rect(
                x, y, minOf(bounds.right, enclosing.right + 1) - x,
                minOf(bounds.bottom, enclosing.bottom + 1) - y
            )
        )
        try {
            val geometry = region.rotatedRect()
            val (firstX, firstY) = geometry.point((1.0 - region.width) / 2, (1.0 - region.height) / 2)
            val (nextX, nextY) = geometry.point((3.0 - region.width) / 2, (1.0 - region.height) / 2)
            val transform = Mat(2, 3, CvType.CV_64F)
            try {
                val cos = nextX - firstX
                val sin = nextY - firstY
                transform.put(0, 0, cos, -sin, firstX - x - 0.5, sin, cos, firstY - y - 0.5)
                val output = Mat()
                try {
                    Imgproc.warpAffine(
                        input, output, transform, Size(region.width.toDouble(), region.height.toDouble()),
                        Imgproc.INTER_LINEAR or Imgproc.WARP_INVERSE_MAP, Core.BORDER_REPLICATE,
                    )
                    return output
                } catch (failure: Throwable) {
                    output.release()
                    throw failure
                }
            } finally {
                transform.release()
            }
        } finally {
            input.release()
        }
    }

    fun screenshotPoint(region: PixelRect, x: Double, y: Double): Pair<Double, Double> =
        if (region.angleDegrees == 0.0) (region.left + x) to (region.top + y)
        else region.rotatedRect().point(x + 0.5 - region.width / 2.0, y + 0.5 - region.height / 2.0)
            .let { (screenX, screenY) -> (screenX - 0.5) to (screenY - 0.5) }

    fun screenshotRegion(region: PixelRect, x: Double, y: Double, width: Double, height: Double): PixelRect {
        val geometry = region.rotatedRect()
        val (centerX, centerY) = geometry.point(
            x + width / 2 - region.width / 2.0, y + height / 2 - region.height / 2.0,
        )
        return geometry.copy(centerX = centerX, centerY = centerY, width = width, height = height).roundedPixels()
    }
}
