package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.vision.HstmTemplates
import club.xiaojiawei.hs.vision.calibration.AndroidCalibrationFiles
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.DataInputStream

/**
 * 在已确认弹窗的同一帧内定位按钮文字，排版偏移由画面确定。
 * @author 肖嘉威
 * @date 2026/12/12 15:40
 */
object PopupButtonLocator {
    fun locate(
        locator: GameLayoutLocator, manifest: String, anchor: String,
        read: (String) -> ByteArray, pixels: (PixelRect, IntArray) -> Unit,
    ): ProjectedInput? {
        val document = read(manifest).inputStream().bufferedReader().use(AndroidCalibrationFiles::readResultTemplate)
        val button = document.regions.singleOrNull { it.binding?.anchor == anchor } ?: return null
        val viewport = locator.viewport.bounds
        val binding = button.binding ?: return null
        val area = binding.project(locator) ?: return null
        if (area.angleDegrees != 0.0) return null
        val scene = locator.controlScene(binding.anchor) ?: return null
        val hit = locator.control(binding.anchor, scene)?.hitBounds ?: return null
        if (area.height > hit.height || area.width > hit.width) return null
        val search = PixelRect(
            maxOf(viewport.left, area.left - hit.width), maxOf(viewport.top, area.top - hit.height),
            minOf(viewport.right, area.right + hit.width), minOf(viewport.bottom, area.bottom + hit.height),
        )
        val bytes = read(button.template)
        val samples = DataInputStream(bytes.inputStream()).use { HstmTemplates.read(it, bytes.size.toLong()) }.samples
        val rgb = IntArray(search.width * search.height)
        pixels(search, rgb)
        val gray = Mat(search.height, search.width, CvType.CV_32FC1)
        val reference = Mat()
        val scaled = Mat()
        val scores = Mat()
        try {
            gray.put(0, 0, FloatArray(rgb.size) { index ->
                val color = rgb[index]
                (color ushr 16 and 255) * 0.299f + (color ushr 8 and 255) * 0.587f + (color and 255) * 0.114f
            })
            var score = Double.NEGATIVE_INFINITY
            var match: PixelRect? = null
            for (sample in samples) {
                reference.create(sample.height, sample.width, CvType.CV_32FC1)
                reference.put(0, 0, FloatArray(sample.centered.size) { sample.centered[it].toFloat() })
                Imgproc.resize(reference, scaled, Size(area.width.toDouble(), area.height.toDouble()))
                Imgproc.matchTemplate(gray, scaled, scores, Imgproc.TM_CCOEFF_NORMED)
                val best = Core.minMaxLoc(scores)
                if (best.maxVal >= button.threshold && best.maxVal > score) {
                    score = best.maxVal
                    match = area.translated(
                        search.left + best.maxLoc.x.toInt() - area.left,
                        search.top + best.maxLoc.y.toInt() - area.top,
                    )
                }
            }
            val center = match?.midpoint() ?: return null
            val origin = hit.midpoint()
            val bounds = hit.translated(center.x - origin.x, center.y - origin.y)
            return locator.viewport.input(ProjectedInput(bounds.midpoint(), bounds))
        } finally {
            scores.release()
            scaled.release()
            reference.release()
            gray.release()
        }
    }
}
