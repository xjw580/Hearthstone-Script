package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.RelativeRect
import club.xiaojiawei.hs.vision.capture.FramePixels
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Path
import javax.imageio.ImageIO

/**
 * 图像模板匹配工具
 * @author 肖嘉威
 * @date 2026/11/10 00:19
 */
object ImageTemplateMatcherOpenCV {

    /**
     * 从对局当前帧提取交互前的基准区域，匹配器由调用方释放。
     */
    fun prepare(image: FramePixels, region: PixelRect): Result<Matcher> = cvResult {
        val baseline = sample(image.width, image.height, region) { buffer, area ->
            buffer.update(image, area.x, area.y, area.width, area.height)
        }
        Matcher(OpenCvTemplateMatcher(listOf(baseline)))
    }

    fun load(path: Path): Result<ImageTemplates> = ImageTemplateMatcher.load(path)

    /**
     * 传入待测图片路径和模板文件路径，每次调用都会加载模板文件。
     */
    fun detect(
        imagePath: Path,
        rect: NormalizedRect,
        templatePath: Path,
        threshold: Double,
    ): Result<TemplateMatchResult> = load(templatePath).fold(
        onSuccess = { detect(imagePath, rect, it, threshold) },
        onFailure = { Result.failure(it) },
    )

    /**
     * 传入待测图片路径和已加载的模板。
     */
    fun detect(
        imagePath: Path,
        rect: NormalizedRect,
        imageTemplates: ImageTemplates,
        threshold: Double,
    ): Result<TemplateMatchResult> = cvResult { readImage(imagePath) }.fold(
        onSuccess = { detect(it, rect, imageTemplates, threshold) },
        onFailure = { Result.failure(it) },
    )

    /**
     * 传入完整截图和模板文件路径，每次调用都会加载模板文件。
     */
    fun detect(
        image: BufferedImage,
        rect: NormalizedRect,
        templatePath: Path,
        threshold: Double,
    ): Result<TemplateMatchResult> = load(templatePath).fold(
        onSuccess = { detect(image, rect, it, threshold) },
        onFailure = { Result.failure(it) },
    )

    /**
     * 传入完整截图、搜索位置和已加载的模板，返回最高匹配分数。
     * 搜索边距在图像边界截断；偏移以模板分辨率的像素表示。
     */
    fun detect(
        image: BufferedImage,
        rect: NormalizedRect,
        imageTemplates: ImageTemplates,
        threshold: Double,
    ): Result<TemplateMatchResult> = cvResult {
        prepare(imageTemplates).getOrThrow().use { it.detect(image, rect, threshold).getOrThrow() }
    }

    /**
     * 将参考模板转换为可跨帧复用的 OpenCV 矩阵。
     */
    fun prepare(imageTemplates: ImageTemplates, verificationRect: RelativeRect? = null): Result<Matcher> = cvResult {
        Matcher(OpenCvTemplateMatcher(imageTemplates.entries, verificationRect))
    }

    /**
     * 适配桌面截图坐标和灰度缓存。
     */
    class Matcher internal constructor(
        private val matcher: OpenCvTemplateMatcher,
    ) : AutoCloseable {
        private val imageBuffer = VisionImage()

        @Synchronized
        fun detect(
            image: BufferedImage,
            rect: NormalizedRect,
            threshold: Double,
            onArea: ((PixelRect) -> Unit)? = null
        ): Result<TemplateMatchResult> =
            detect(image.width, image.height, rect, threshold, onArea) { area ->
                val gray = imageBuffer.update(image, area.x, area.y, area.width, area.height).gray32()
                gray.submat(0, gray.rows(), 0, gray.cols())
            }

        @Synchronized
        fun detect(
            image: BufferedImage, region: PixelRect, threshold: Double, onArea: ((PixelRect) -> Unit)? = null,
        ): Result<TemplateMatchResult> = detectPixels(image.width, image.height, region, threshold, onArea) { area ->
            val gray = imageBuffer.update(image, area.x, area.y, area.width, area.height).gray32()
            gray.submat(0, gray.rows(), 0, gray.cols())
        }

        @Synchronized
        fun detect(
            image: FramePixels, region: PixelRect, threshold: Double, onArea: ((PixelRect) -> Unit)? = null,
        ): Result<TemplateMatchResult> {
            try {
                return detectPixels(image.width, image.height, region, threshold, onArea) { area ->
                    val gray = imageBuffer.update(image, area.x, area.y, area.width, area.height).gray32()
                    gray.submat(0, gray.rows(), 0, gray.cols())
                }
            } finally {
                imageBuffer.clearInput()
            }
        }

        @Synchronized
        fun detect(
            image: FramePixels,
            rect: NormalizedRect,
            threshold: Double,
            onArea: ((PixelRect) -> Unit)? = null
        ): Result<TemplateMatchResult> {
            try {
                return detect(image.width, image.height, rect, threshold, onArea) { area ->
                    val gray = imageBuffer.update(image, area.x, area.y, area.width, area.height).gray32()
                    gray.submat(0, gray.rows(), 0, gray.cols())
                }
            } finally {
                imageBuffer.clearInput()
            }
        }

        /**
         * 输入由调用方持有并管理，可在同一帧上复用灰度缓存。
         */
        @Synchronized
        fun detect(image: VisionImage, rect: NormalizedRect, threshold: Double): Result<TemplateMatchResult> =
            detect(image.width, image.height, rect, threshold) { area -> image.gray32().submat(area) }

        @Synchronized
        override fun close() {
            matcher.close()
            imageBuffer.close()
        }

        private fun detect(
            width: Int, height: Int, rect: NormalizedRect, threshold: Double,
            onArea: ((PixelRect) -> Unit)? = null, grayRegion: (Rect) -> Mat,
        ): Result<TemplateMatchResult> = cvResult {
            val region = bounds(width, height, rect)
            matcher.detect(PixelRect(0, 0, width, height), height, region, threshold, onArea, grayRegion)
        }

        private fun detectPixels(
            width: Int, height: Int, region: PixelRect, threshold: Double,
            onArea: ((PixelRect) -> Unit)?, grayRegion: (Rect) -> Mat,
        ): Result<TemplateMatchResult> = cvResult {
            matcher.detect(PixelRect(0, 0, width, height), height, region, threshold, onArea, grayRegion)
        }
    }

    private fun bounds(width: Int, height: Int, rect: NormalizedRect): PixelRect =
        rect.pixels(width, height).also { requireRegion(PixelRect(0, 0, width, height), it) }

    private fun requireRegion(frame: PixelRect, region: PixelRect) {
        if (region.width < 8)
            throw IOException("选区宽度为 ${region.width} 像素，请拉宽到至少 8 像素。")
        if (region.height < 8)
            throw IOException("选区高度为 ${region.height} 像素，请拉高到至少 8 像素。")
        if (!frame.contains(region)) {
            throw IOException("选区超出图片边界，请在 ${frame.width} × ${frame.height} 像素的图片内重新框选。")
        }
    }

    private fun readImage(path: Path): BufferedImage =
        ImageIO.read(path.toFile()) ?: throw IOException("无法读取图片：$path")

    internal fun sample(
        width: Int,
        height: Int,
        region: PixelRect,
        update: (VisionImage, Rect) -> VisionImage,
    ): Template = VisionImage().use { buffer ->
        val frame = PixelRect(0, 0, width, height)
        requireRegion(frame, region)
        val gray = RotatedRegionImage.crop(frame, region) { area ->
            val source = update(buffer, area).gray32()
            source.submat(0, source.rows(), 0, source.cols())
        }
        try {
            template(gray, height)
        } finally {
            gray.release()
        }
    }

    private fun template(gray: Mat, referenceHeight: Int): Template {
        val pixels = FloatArray(gray.cols() * gray.rows())
        gray.get(0, 0, pixels)
        val mean = Core.mean(gray).`val`[0]
        val template = Template(
            referenceHeight, gray.cols(), gray.rows(), DoubleArray(pixels.size) { pixels[it].toDouble() - mean },
        )
        if (!template.energy.isFinite() || template.energy / pixels.size < 1.0) throw IOException("模板缺少有效纹理")
        return template
    }
}
