package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.RelativeRect
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

/**
 * 用 OpenCV 对平台提供的灰度区域匹配参考模板。
 * [verificationRect] 相对模板自身归一化，要求同一偏移下整图和局部均达到匹配阈值。
 * @author 肖嘉威
 * @date 2026/11/26 15:30
 */
class OpenCvTemplateMatcher(
    private val templates: List<Template>, verificationRect: RelativeRect? = null,
) : AutoCloseable {
    private val verificationAreas = verificationRect?.let { rect ->
        templates.map { template ->
            val area = CoordinateTransform.viewport(template.width, template.height).pixelRect(rect)
            require(
                area.angleDegrees == 0.0 && area.width >= 8 && area.height >= 8 &&
                        PixelRect(0, 0, template.width, template.height).contains(area)
            ) { "模板复核区域无效" }
            area
        }
    }
    private val matrices = prepare(templates)
    private val search = Mat()
    private val scores = Mat()
    private val verificationScores = verificationAreas?.let { Mat() }
    private val sum = Mat()
    private val squares = Mat()
    private var sums = DoubleArray(0)
    private var squareSums = DoubleArray(0)
    private var values = FloatArray(0)
    private var closed = false

    /**
     * [bounds] 和 [region] 使用同一截图坐标系。[grayRegion] 返回匹配器负责释放的区域矩阵。
     * [referenceHeight] 与制作模板时的参考高度口径一致。
     */
    @Synchronized
    fun detect(
        bounds: PixelRect, referenceHeight: Int, region: PixelRect, threshold: Double,
        onArea: ((PixelRect) -> Unit)? = null, grayRegion: (Rect) -> Mat,
    ): TemplateMatchResult {
        check(!closed) { "模板匹配器已关闭" }
        require(threshold in 0.0..1.0) { "阈值必须在 [0, 1] 内" }
        require(referenceHeight >= bounds.height && bounds.contains(region)) { "模板区域为空或超出可读画面" }
        var best = TemplateMatchResult(false, -1.0, 0, 0, 0)
        templates.forEachIndexed { index, template ->
            val result = match(bounds, referenceHeight, region, template, index, matrices[index], onArea, grayRegion)
            if (index == 0 || result.score > best.score) best = result
        }
        return best.copy(matched = best.score >= threshold)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        matrices.forEach(Mat::release)
        search.release()
        scores.release()
        verificationScores?.release()
        sum.release()
        squares.release()
        sums = DoubleArray(0)
        squareSums = DoubleArray(0)
        values = FloatArray(0)
    }

    private fun match(
        bounds: PixelRect, referenceHeight: Int, b: PixelRect, template: Template,
        index: Int, templateMat: Mat, onArea: ((PixelRect) -> Unit)?, grayRegion: (Rect) -> Mat,
    ): TemplateMatchResult {
        val pad = (PADDING * referenceHeight.toDouble() / template.referenceHeight).toInt().coerceAtLeast(1)
        val rotationPad = if (b.angleDegrees == 0.0) 0 else rotatedPadding(bounds, b, pad)
        val left = if (b.angleDegrees == 0.0) minOf(pad, b.left - bounds.left) else rotationPad
        val top = if (b.angleDegrees == 0.0) minOf(pad, b.top - bounds.top) else rotationPad
        val right = if (b.angleDegrees == 0.0) minOf(pad, bounds.right - b.right) else rotationPad
        val bottom = if (b.angleDegrees == 0.0) minOf(pad, bounds.bottom - b.bottom) else rotationPad
        val templateLeft = (left.toDouble() * PADDING / pad).roundToInt()
        val templateTop = (top.toDouble() * PADDING / pad).roundToInt()
        val templateRight = (right.toDouble() * PADDING / pad).roundToInt()
        val templateBottom = (bottom.toDouble() * PADDING / pad).roundToInt()
        val sampling = PixelRect(b.left - left, b.top - top, b.right + right, b.bottom + bottom, b.angleDegrees)
        onArea?.invoke(sampling)
        val gray = RotatedRegionImage.crop(bounds, sampling, grayRegion)
        try {
            Imgproc.resize(
                gray, search, Size(
                    (template.width + templateLeft + templateRight).toDouble(),
                    (template.height + templateTop + templateBottom).toDouble(),
                ), 0.0, 0.0, Imgproc.INTER_LINEAR
            )
        } finally {
            gray.release()
        }
        Imgproc.matchTemplate(search, templateMat, scores, Imgproc.TM_CCOEFF_NORMED)
        verificationAreas?.get(index)?.let { verify(templateMat, it, checkNotNull(verificationScores)) }

        // 排除窗口灰度方差小于 1 的候选区域。
        Imgproc.integral2(search, sum, squares, CvType.CV_64F, CvType.CV_64F)
        if (sums.size < sum.total()) {
            sums = DoubleArray(sum.total().toInt())
            squareSums = DoubleArray(squares.total().toInt())
        }
        if (values.size < scores.total()) values = FloatArray(scores.total().toInt())
        sum.get(0, 0, sums)
        squares.get(0, 0, squareSums)
        scores.get(0, 0, values)
        val stride = sum.cols()
        val count = template.centered.size
        var best = TemplateMatchResult(false, -1.0, index, 0, 0)
        for (y in 0 until scores.rows()) for (x in 0 until scores.cols()) {
            val topLeft = y * stride + x
            val topRight = topLeft + template.width
            val bottomLeft = (y + template.height) * stride + x
            val bottomRight = bottomLeft + template.width
            val total = sums[bottomRight] - sums[topRight] - sums[bottomLeft] + sums[topLeft]
            val squared = squareSums[bottomRight] - squareSums[topRight] -
                    squareSums[bottomLeft] + squareSums[topLeft]
            val variance = (squared - total * total / count) / count
            val score = values[y * scores.cols() + x].toDouble()
            if (variance >= 1.0 && score.isFinite() && score > best.score) {
                best =
                    TemplateMatchResult(false, score.coerceIn(-1.0, 1.0), index, x - templateLeft, y - templateTop)
            }
        }
        if (b.angleDegrees == 0.0 || best.score < 0) return best
        val geometry = sampling.rotatedRect()
        val scaleX = sampling.width.toDouble() / search.cols()
        val scaleY = sampling.height.toDouble() / search.rows()
        val (x, y) = geometry.point(
            (best.offsetX + templateLeft + template.width / 2.0) * scaleX - sampling.width / 2.0,
            (best.offsetY + templateTop + template.height / 2.0) * scaleY - sampling.height / 2.0,
        )
        return best.copy(screenRegion = geometry.copy(centerX = x, centerY = y,
            width = template.width * scaleX, height = template.height * scaleY))
    }

    private fun verify(template: Mat, area: PixelRect, result: Mat) {
        val part = template.submat(area.top, area.bottom, area.left, area.right)
        val candidates = search.submat(
            area.top, area.bottom + scores.rows() - 1, area.left, area.right + scores.cols() - 1,
        )
        try {
            Imgproc.matchTemplate(candidates, part, result, Imgproc.TM_CCOEFF_NORMED)
            Core.min(scores, result, scores)
        } finally {
            candidates.release()
            part.release()
        }
    }

    private fun rotatedPadding(bounds: PixelRect, region: PixelRect, maxPadding: Int): Int {
        var low = 0
        var high = maxPadding
        while (low < high) {
            val pad = low + (high - low + 1) / 2
            val expanded = region.copy(
                left = region.left - pad, top = region.top - pad,
                right = region.right + pad, bottom = region.bottom + pad,
            )
            if (bounds.contains(expanded)) low = pad else high = pad - 1
        }
        return low
    }

    private companion object {
        const val PADDING = 6

        fun prepare(templates: List<Template>): List<Mat> {
            val matrices = mutableListOf<Mat>()
            try {
                templates.forEach { template ->
                    val matrix = Mat(template.height, template.width, CvType.CV_32FC1)
                    matrices += matrix
                    matrix.put(0, 0, FloatArray(template.centered.size) { template.centered[it].toFloat() })
                }
                return matrices
            } catch (failure: Throwable) {
                matrices.forEach(Mat::release)
                throw failure
            }
        }
    }
}
