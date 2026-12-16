package club.xiaojiawei.hs.vision.features

import club.xiaojiawei.hs.vision.VisionImage
import club.xiaojiawei.hs.vision.cvResult
import nu.pattern.OpenCV
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.Rect
import java.awt.image.BufferedImage

/**
 * SIFT 特征匹配及单应性校验
 * @author 肖嘉威
 * @date 2026/11/10 00:23
 */
class SiftMatcher(
    spec: SiftMatchSpec = SiftMatchSpec(),
    extraction: SiftExtractionSpec = SiftExtractionSpec(),
) : AutoCloseable {
    init {
        OpenCV.loadLocally()
    }

    private val imageBuffer = VisionImage()
    private val matching = SiftMatching(spec, extraction)
    private var closed = false

    data class InlierCenter(val x: Double, val y: Double)

    data class Match(val matched: Boolean, val matches: Int, val inliers: Int, val inlierCenter: InlierCenter? = null)

    /**
     * 输入像素由调用方持有；缓冲及匹配器跨帧复用，同一实例不得并发使用。
     */
    fun match(image: BufferedImage, reference: SiftFeatures): Result<Match> =
        match(imageBuffer.update(image), reference)

    fun match(image: VisionImage, reference: SiftFeatures): Result<Match> = cvResult {
        reference.checkOpen()
        match(image.gray8(), reference.points, reference.descriptors).getOrThrow()
    }

    fun match(observedGray: Mat, reference: SiftFeatures, mask: Mat? = null): Result<Match> {
        reference.checkOpen()
        return match(observedGray, reference.points, reference.descriptors, mask)
    }

    /**
     * 提取一份可供多个参考模板使用的特征；结果由调用方关闭。
     * 设置 maxDimension 时缩放后提取，关键点仍使用输入图像像素坐标。
     */
    fun extract(image: VisionImage): Result<SiftFeatures> = cvResult {
        check(!closed) { "特征匹配器已关闭" }
        val extractedPoints = MatOfKeyPoint()
        val extractedDescriptors = Mat()
        try {
            matching.extractInto(image.gray8(), null, extractedPoints, extractedDescriptors)
            SiftFeatures(extractedPoints, extractedDescriptors)
        } catch (failure: Throwable) {
            extractedPoints.release()
            extractedDescriptors.release()
            throw failure
        }
    }

    /**
     * 比较已经提取的特征，不重复计算 SIFT；返回坐标属于 observed 的输入图像。
     */
    fun match(observed: SiftFeatures, reference: SiftFeatures): Result<Match> = cvResult {
        check(!closed) { "特征匹配器已关闭" }
        observed.checkOpen()
        reference.checkOpen()
        matching.matchFeatures(observed.points, observed.descriptors, reference.points, reference.descriptors).desktop()
    }

    /**
     * 输入为灰度图和同尺寸掩码；返回中心使用输入图像像素坐标。
     * 输入矩阵仍由调用方持有；同一实例不得并发使用。
     */
    fun match(
        observedGray: Mat,
        referencePoints: MatOfKeyPoint,
        referenceDescriptors: Mat,
        mask: Mat? = null,
    ): Result<Match> = cvResult {
        check(!closed) { "特征匹配器已关闭" }
        matching.match(observedGray, referencePoints, referenceDescriptors, mask).desktop()
    }

    fun matchArtwork(
        gray: Mat, region: SiftMatching.ArtworkRegion, referencePoints: MatOfKeyPoint, referenceDescriptors: Mat,
    ): Result<Match> = cvResult { matching.matchArtwork(gray, region, referencePoints, referenceDescriptors).desktop() }

    fun matchPortrait(gray: Mat, area: Rect, referencePoints: MatOfKeyPoint, referenceDescriptors: Mat): Result<Match> =
        cvResult { matching.matchPortrait(gray, area, referencePoints, referenceDescriptors).desktop() }

    private fun SiftMatching.Match.desktop() = Match(
        matched, matches, inliers, inlierCenter?.let { InlierCenter(it.x, it.y) },
    )

    override fun close() {
        if (closed) return
        closed = true
        matching.close()
        imageBuffer.close()
    }
}
