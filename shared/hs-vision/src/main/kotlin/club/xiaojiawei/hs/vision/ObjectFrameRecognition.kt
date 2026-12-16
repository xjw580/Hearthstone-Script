package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.RelativeRect
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

/**
 * 在归一化截图中根据对象模板和边缘结构定位实体。
 * @author 肖嘉威
 * @date 2026/11/26 15:46
 */
object ObjectFrameRecognition {
    data class MaskRegion(
        val left: Double, val right: Double, val top: Double, val bottom: Double, val angleDegrees: Double = 0.0,
    )
    data class Detection(val rect: Rect, val score: Double)

    fun mask(frame: Mat, regions: List<MaskRegion>?): Mat =
        Mat.zeros(frame.rows(), frame.cols(), CvType.CV_8UC1).also { mask ->
            if (regions != null) {
                regions.forEach { region ->
                    if (region.angleDegrees == 0.0) {
                        Imgproc.rectangle(
                            mask,
                            Point(region.left * frame.cols(), region.top * frame.rows()),
                            Point(region.right * frame.cols() - 1, region.bottom * frame.rows() - 1),
                            Scalar(255.0), -1,
                        )
                    } else {
                        val transform = CoordinateTransform(0.0, 0.0, frame.cols().toDouble(), frame.rows().toDouble())
                        val geometry = transform.rotatedRect(
                            RelativeRect(region.left, region.top, region.right, region.bottom, region.angleDegrees),
                        )
                        val points = MatOfPoint(*geometry.corners().map { (x, y) ->
                            Point((x - 0.5).roundToInt().toDouble(), (y - 0.5).roundToInt().toDouble())
                        }.toTypedArray())
                        try {
                            Imgproc.fillConvexPoly(mask, points, Scalar(255.0))
                        } finally {
                            points.release()
                        }
                    }
                }
                return@also
            }
            // 只保留椭圆边缘，避开头像、下方攻血数字及上方状态图标。
            val center = Point(frame.cols() / 2.0, frame.rows() * 0.45)
            Imgproc.ellipse(
                mask, center, Size(frame.cols() * 0.46, frame.rows() * 0.43),
                0.0, 0.0, 360.0, Scalar(255.0), -1
            )
            Imgproc.ellipse(
                mask, center, Size(frame.cols() * 0.35, frame.rows() * 0.34),
                0.0, 0.0, 360.0, Scalar(0.0), -1
            )
            Imgproc.rectangle(
                mask, Point(0.0, frame.rows() * 0.68),
                Point(frame.cols().toDouble(), frame.rows().toDouble()), Scalar(0.0), -1
            )
        }

    fun maskRegion(sample: RelativeRect, part: RelativeRect, sourceAspect: Double?): MaskRegion {
        if (sample.angleDegrees == 0.0 && part.angleDegrees == 0.0) {
            return MaskRegion(
                (part.left - sample.left) / (sample.right - sample.left),
                (part.right - sample.left) / (sample.right - sample.left),
                (part.top - sample.top) / (sample.bottom - sample.top),
                (part.bottom - sample.top) / (sample.bottom - sample.top),
            )
        }
        val transform = CoordinateTransform(0.0, 0.0, requireNotNull(sourceAspect) { "旋转掩码缺少原图宽高比" }, 1.0)
        val parent = transform.rotatedRect(sample)
        val child = transform.rotatedRect(part)
        val x = parent.localX(child.centerX, child.centerY) + parent.width / 2
        val y = parent.localY(child.centerX, child.centerY) + parent.height / 2
        return MaskRegion(
            (x - child.width / 2) / parent.width, (x + child.width / 2) / parent.width,
            (y - child.height / 2) / parent.height, (y + child.height / 2) / parent.height,
            (part.angleDegrees % 360) - (sample.angleDegrees % 360),
        )
    }

    fun templateScores(edges: Mat, frame: Mat, mask: Mat): Mat {
        val scores = Mat()
        try {
            Imgproc.matchTemplate(edges, frame, scores, Imgproc.TM_CCORR_NORMED, mask)
            return scores
        } catch (failure: Exception) {
            scores.release()
            throw failure
        }
    }

    fun detect(
        gray: Mat, area: Rect, frames: List<Mat>, threshold: Double, match: (Mat, Int) -> Mat,
    ): List<Detection> {
        val crop = gray.submat(area)
        val edges = try {
            edgeImage(crop)
        } finally {
            crop.release()
        }
        val candidates = mutableListOf<Detection>()
        try {
            for ((index, template) in frames.withIndex()) {
                if (edges.cols() < template.cols() || edges.rows() < template.rows()) continue
                val scores = match(edges, index)
                try {
                    val values = FloatArray(scores.total().toInt())
                    scores.get(0, 0, values)
                    for (i in values.indices) if (!values[i].isFinite()) values[i] = -1f
                    scores.put(0, 0, values)
                    while (true) {
                        val peak = Core.minMaxLoc(scores)
                        if (peak.maxVal < threshold || peak.maxVal <= 0.0) break
                        val x = peak.maxLoc.x.toInt()
                        val y = peak.maxLoc.y.toInt()
                        candidates += Detection(
                            Rect(area.x + x, area.y + y, template.cols(), template.rows()),
                            peak.maxVal
                        )
                        Imgproc.rectangle(
                            scores,
                            Point(
                                maxOf(0, x - template.cols() / 2).toDouble(),
                                maxOf(0, y - template.rows() / 2).toDouble()
                            ),
                            Point(
                                minOf(scores.cols() - 1, x + template.cols() / 2).toDouble(),
                                minOf(scores.rows() - 1, y + template.rows() / 2).toDouble()
                            ), Scalar(-1.0), -1
                        )
                    }
                } finally {
                    scores.release()
                }
            }
        } finally {
            edges.release()
        }
        val selected = mutableListOf<Detection>()
        for (candidate in candidates.sortedByDescending { it.score }) {
            val rect = candidate.rect
            if (selected.none {
                    val other = it.rect
                    val width =
                        (minOf(rect.x + rect.width, other.x + other.width) - maxOf(rect.x, other.x)).coerceAtLeast(0)
                    val height =
                        (minOf(rect.y + rect.height, other.y + other.height) - maxOf(rect.y, other.y)).coerceAtLeast(0)
                    width.toDouble() * height / minOf(rect.area(), other.area()) > 0.5
                }) selected += candidate
        }
        return selected.sortedWith(compareBy<Detection> { it.rect.y }.thenBy { it.rect.x })
    }

    fun edgeImage(gray: Mat): Mat {
        val edges = Mat()
        try {
            Imgproc.Canny(gray, edges, 50.0, 130.0)
            Imgproc.GaussianBlur(edges, edges, Size(3.0, 3.0), 0.0)
            return edges
        } catch (e: Exception) {
            edges.release()
            throw e
        }
    }
}
