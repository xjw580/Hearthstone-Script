package club.xiaojiawei.hs.vision.features

import club.xiaojiawei.hs.vision.VisionImage
import club.xiaojiawei.hs.vision.cvResult
import org.opencv.core.*
import org.opencv.features2d.SIFT
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.awt.image.BufferedImage
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * 提取、保存和复用图像 SIFT 特征
 * @author 肖嘉威
 * @date 2026/11/10 00:22
 */
class SiftFeatures internal constructor(
    /**
     * 特征对象持有的关键点；调用方不得修改或单独释放。
     */
    val points: MatOfKeyPoint,
    /**
     * 特征对象持有的描述子；调用方不得修改或单独释放。
     */
    val descriptors: Mat,
) : AutoCloseable {
    private var closed = false

    val size: Int
        get() {
            checkOpen()
            return descriptors.rows()
        }

    internal fun checkOpen() = check(!closed) { "图像特征已关闭" }

    fun save(path: Path): Result<Path> = cvResult {
        checkOpen()
        path.toAbsolutePath().parent?.let(Files::createDirectories)
        DataOutputStream(Files.newOutputStream(path).buffered()).use { output ->
            output.writeInt(SIFT_FEATURES_MAGIC)
            output.writeInt(SIFT_FEATURES_FORMAT)
            val keyPoints = points.toArray()
            output.writeInt(keyPoints.size)
            keyPoints.forEach {
                output.writeFloat(it.pt.x.toFloat())
                output.writeFloat(it.pt.y.toFloat())
                output.writeFloat(it.size)
                output.writeFloat(it.angle)
                output.writeFloat(it.response)
                output.writeInt(it.octave)
                output.writeInt(it.class_id)
            }
            val values = FloatArray(keyPoints.size * 128)
            if (values.isNotEmpty()) descriptors.get(0, 0, values)
            values.forEach(output::writeFloat)
        }
        path
    }

    override fun close() {
        if (closed) return
        closed = true
        points.release()
        descriptors.release()
    }

    companion object {
        fun fromImage(path: Path, spec: SiftExtractionSpec = SiftExtractionSpec()): Result<SiftFeatures> =
            cvResult { fromImage(Files.readAllBytes(path), spec).getOrThrow() }

        fun fromImage(image: ByteArray, spec: SiftExtractionSpec = SiftExtractionSpec()): Result<SiftFeatures> =
            cvResult {
                val points = MatOfKeyPoint()
                val descriptors = Mat()
                try {
                    extract(image, points, descriptors, spec).getOrThrow()
                    if (descriptors.empty()) throw IOException("图像未提取到有效特征")
                    SiftFeatures(points, descriptors)
                } catch (failure: Throwable) {
                    points.release()
                    descriptors.release()
                    throw failure
                }
            }

        fun fromImage(image: BufferedImage, spec: SiftExtractionSpec = SiftExtractionSpec()): Result<SiftFeatures> =
            VisionImage().use { fromImage(it.update(image), spec) }

        /**
         * 从可复用图像缓冲准备参考特征；无有效纹理时返回失败。
         * 结果由调用方关闭，不持有输入图像；关键点使用按 spec 缩放后的像素坐标。
         */
        fun fromImage(image: VisionImage, spec: SiftExtractionSpec = SiftExtractionSpec()): Result<SiftFeatures> =
            cvResult {
                val points = MatOfKeyPoint()
                val descriptors = Mat()
                try {
                    extractGray(image.gray8(), points, descriptors, spec)
                    if (descriptors.empty()) throw IOException("图像未提取到有效特征")
                    SiftFeatures(points, descriptors)
                } catch (failure: Throwable) {
                    points.release()
                    descriptors.release()
                    throw failure
                }
            }

        fun load(path: Path): Result<SiftFeatures> = cvResult {
            val points = MatOfKeyPoint()
            val descriptors = Mat()
            try {
                readSiftFeatures(Files.readAllBytes(path), path.toString(), points, descriptors)
                SiftFeatures(points, descriptors)
            } catch (failure: Throwable) {
                points.release()
                descriptors.release()
                throw failure
            }
        }

        /**
         * 将结果写入调用方持有的矩阵；矩阵由调用方释放。
         */
        fun extract(image: ByteArray, points: MatOfKeyPoint, descriptors: Mat, spec: SiftExtractionSpec): Result<Unit> =
            cvResult {
                val bytes = MatOfByte(*image)
                val source = try {
                    Imgcodecs.imdecode(bytes, Imgcodecs.IMREAD_COLOR)
                } finally {
                    bytes.release()
                }
                val gray = Mat()
                try {
                    if (source.empty()) throw IOException("无法解码图片")
                    Imgproc.cvtColor(source, gray, Imgproc.COLOR_BGR2GRAY)
                    extractGray(gray, points, descriptors, spec)
                } finally {
                    gray.release()
                    source.release()
                }
            }

        private fun extractGray(gray: Mat, points: MatOfKeyPoint, descriptors: Mat, spec: SiftExtractionSpec) {
            val resized = Mat()
            val mask = Mat()
            val sift = SIFT.create(spec.maxFeatures, spec.octaveLayers, spec.contrastThreshold)
            try {
                val dimension = spec.maxDimension
                val input = if (dimension == null) gray else {
                    val scale = dimension.toDouble() / maxOf(gray.cols(), gray.rows())
                    Imgproc.resize(gray, resized, Size(), scale, scale, Imgproc.INTER_AREA)
                    resized
                }
                sift.detectAndCompute(input, mask, points, descriptors)
            } finally {
                mask.release()
                resized.release()
            }
        }
    }
}
