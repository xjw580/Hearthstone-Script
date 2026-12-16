package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.RelativeRect
import club.xiaojiawei.hs.vision.ImageTemplateMatcherOpenCV
import club.xiaojiawei.hs.vision.ImageTemplates
import club.xiaojiawei.hs.vision.NormalizedRect
import club.xiaojiawei.hs.vision.TemplateMatchResult
import club.xiaojiawei.hs.vision.capture.FramePixels
import java.awt.image.BufferedImage
import java.nio.file.Path

/**
 * 炉石窗口坐标的模板匹配适配
 * @author 肖嘉威
 * @date 2026/10/27 22:10
 */
object ImageTemplateMatcherOpenCV {
    private fun GameRect.region() = NormalizedRect(left, right, top, bottom, angleDegrees)

    fun load(path: Path) = ImageTemplateMatcherOpenCV.load(path)

    fun detect(
        imagePath: Path,
        rect: GameRect,
        imageTemplates: ImageTemplates,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcherOpenCV.detect(imagePath, rect.region(), imageTemplates, threshold)

    fun detect(
        imagePath: Path,
        rect: GameRect,
        templatePath: Path,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcherOpenCV.detect(imagePath, rect.region(), templatePath, threshold)

    fun detect(
        image: BufferedImage,
        rect: GameRect,
        imageTemplates: ImageTemplates,
        threshold: Double = 0.75,
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcherOpenCV.detect(image, rect.region(), imageTemplates, threshold)

    fun detect(
        image: BufferedImage,
        rect: GameRect,
        templatePath: Path,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcherOpenCV.detect(image, rect.region(), templatePath, threshold)

    fun prepare(image: FramePixels, region: PixelRect): Result<Matcher> =
        ImageTemplateMatcherOpenCV.prepare(image, region).map(::Matcher)

    fun prepare(imageTemplates: ImageTemplates, verificationRect: RelativeRect? = null): Result<Matcher> =
        ImageTemplateMatcherOpenCV.prepare(imageTemplates, verificationRect).map(::Matcher)

    class Matcher internal constructor(private val delegate: ImageTemplateMatcherOpenCV.Matcher) :
        AutoCloseable {
        fun detect(image: BufferedImage, rect: GameRect, threshold: Double = 0.75, onArea: ((PixelRect) -> Unit)? = null) =
            delegate.detect(image, rect.region(), threshold, onArea)

        fun detect(image: FramePixels, rect: GameRect, threshold: Double = 0.75, onArea: ((PixelRect) -> Unit)? = null) =
            delegate.detect(image, rect.region(), threshold, onArea)
        fun detect(image: BufferedImage, region: PixelRect, threshold: Double, onArea: ((PixelRect) -> Unit)? = null) =
            delegate.detect(image, region, threshold, onArea)
        fun detect(image: FramePixels, region: PixelRect, threshold: Double, onArea: ((PixelRect) -> Unit)? = null) =
            delegate.detect(image, region, threshold, onArea)

        override fun close() = delegate.close()
    }
}
