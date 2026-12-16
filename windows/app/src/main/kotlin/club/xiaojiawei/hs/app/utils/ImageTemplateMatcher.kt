package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.vision.ImageTemplateMatcher
import club.xiaojiawei.hs.vision.NormalizedRect
import club.xiaojiawei.hs.vision.ImageTemplates
import club.xiaojiawei.hs.vision.TemplateMatchResult
import java.awt.image.BufferedImage
import java.nio.file.Path

/**
 * 炉石窗口坐标的模板匹配适配
 * @author 肖嘉威
 * @date 2026/10/27 20:16
 */
object ImageTemplateMatcher {
    private fun GameRect.region() = NormalizedRect(left, right, top, bottom, angleDegrees)

    fun load(path: Path) = ImageTemplateMatcher.load(path)

    fun detect(
        imagePath: Path,
        rect: GameRect,
        imageTemplates: ImageTemplates,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcher.detect(imagePath, rect.region(), imageTemplates, threshold)

    fun detect(
        imagePath: Path,
        rect: GameRect,
        templatePath: Path,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcher.detect(imagePath, rect.region(), templatePath, threshold)

    fun detect(
        image: BufferedImage,
        rect: GameRect,
        imageTemplates: ImageTemplates,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcher.detect(image, rect.region(), imageTemplates, threshold)

    fun detect(
        image: BufferedImage,
        rect: GameRect,
        templatePath: Path,
        threshold: Double = 0.75
    ): Result<TemplateMatchResult> =
        ImageTemplateMatcher.detect(image, rect.region(), templatePath, threshold)

}
