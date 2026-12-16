package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.vision.HstmTemplates
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.DataInputStream
import java.io.IOException
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.sqrt

/**
 * 图像模板匹配工具
 * @author 肖嘉威
 * @date 2026/11/10 00:19
 */
object ImageTemplateMatcher {
    private const val PADDING = 6

    /**
     * 从路径加载模板文件，成功后可在内存中复用。
     * 读取失败、格式错误或版本不支持时返回失败结果。
     */
    fun load(path: Path): Result<ImageTemplates> = ioResult {
        val file = path.toFile()
        DataInputStream(file.inputStream().buffered()).use { input ->
            val templates = HstmTemplates.read(input, file.length())
            val entries = templates.samples.map { Template(it.referenceHeight, it.width, it.height, it.centered) }
            ImageTemplates(entries, templates.contentRatio)
        }
    }

    /**
     * 直接传入待测图片路径和模板结果文件路径；每次调用都会加载模板文件。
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
     * 运行时输入截图路径、搜索位置和已加载的模板；返回所有模板中的最高匹配分数。
     * rect 可与生成模板时的位置不同，但应对应相同 UI 元素及相同的归一化大小。
     * 图片由接口内部读取；读取失败或图片无法容纳搜索区域时返回失败结果。
     */
    fun detect(
        imagePath: Path,
        rect: NormalizedRect,
        imageTemplates: ImageTemplates,
        threshold: Double,
    ): Result<TemplateMatchResult> = ioResult { readImage(imagePath) }.fold(
        onSuccess = { detect(it, rect, imageTemplates, threshold) },
        onFailure = { Result.failure(it) },
    )

    /**
     * 传入完整截图和模板文件路径；每次调用都会加载模板文件。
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
     * 图像必须容纳按参考高度缩放的六像素搜索边距。
     */
    fun detect(
        image: BufferedImage,
        rect: NormalizedRect,
        imageTemplates: ImageTemplates,
        threshold: Double,
    ): Result<TemplateMatchResult> {
        if (rect.angleDegrees != 0.0) return ImageTemplateMatcherOpenCV.detect(image, rect, imageTemplates, threshold)
        require(threshold.isFinite() && threshold in 0.0..1.0) { "阈值必须在 [0, 1] 内" }
        return ioResult {
            val maxPadding = (PADDING * image.height.toDouble() /
                    imageTemplates.entries.minOf { it.referenceHeight }).toInt().coerceAtLeast(1)
            val b = bounds(image, rect, maxPadding)
            var best = TemplateMatchResult(false, -1.0, 0, 0, 0)
            imageTemplates.entries.forEachIndexed { templateIndex, template ->
                val score = match(image, b, template, templateIndex)
                if (templateIndex == 0 || score.score > best.score) best = score
            }
            best.copy(matched = best.score >= threshold)
        }
    }

    private data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)

    private fun match(image: BufferedImage, b: Bounds, template: Template, index: Int): TemplateMatchResult {
        val pad = (PADDING * image.height.toDouble() / template.referenceHeight).toInt().coerceAtLeast(1)
        val normalized = BufferedImage(
            template.width + 2 * PADDING, template.height + 2 * PADDING,
            BufferedImage.TYPE_INT_RGB
        )
        val graphics = normalized.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            graphics.drawImage(
                image, 0, 0, normalized.width, normalized.height,
                b.x - pad, b.y - pad, b.x + b.width + pad, b.y + b.height + pad, null
            )
        } finally {
            graphics.dispose()
        }
        val search = gray(normalized)
        var best = TemplateMatchResult(false, -1.0, index, 0, 0)
        for (dy in 0..2 * PADDING) for (dx in 0..2 * PADDING) {
            var sum = 0.0
            var sumSquares = 0.0
            var dot = 0.0
            var t = 0
            for (y in 0 until template.height) {
                var pixelIndex = (y + dy) * normalized.width + dx
                repeat(template.width) {
                    val value = search[pixelIndex++]
                    sum += value
                    sumSquares += value * value
                    dot += value * template.centered[t++]
                }
            }
            val variance = (sumSquares - sum * sum / template.centered.size).coerceAtLeast(0.0)
            val score = if (variance / template.centered.size < 1.0) -1.0
            else (dot / sqrt(template.energy * variance)).coerceIn(-1.0, 1.0)
            if (score > best.score) best = TemplateMatchResult(false, score, index, dx - PADDING, dy - PADDING)
        }
        return best
    }

    private fun bounds(image: BufferedImage, rect: NormalizedRect, padding: Int): Bounds {
        val region = rect.pixels(image.width, image.height)
        val b = Bounds(region.left, region.top, region.width, region.height)
        if (b.width < 8 || b.height < 8 || b.x < padding || b.y < padding ||
            b.x.toLong() + b.width + padding > image.width || b.y.toLong() + b.height + padding > image.height
        ) {
            throw IOException("图片无法容纳 rect 及搜索边距：$b，图片=${image.width}x${image.height}")
        }
        return b
    }

    private fun readImage(path: Path): BufferedImage =
        ImageIO.read(path.toFile()) ?: throw IOException("无法读取图片：$path")

    /**
     * 将文件及内容处理失败转为 Result，不捕获调用方的参数错误或其他程序错误。
     */
    private inline fun <T> ioResult(action: () -> T): Result<T> = try {
        Result.success(action())
    } catch (e: IOException) {
        Result.failure(e)
    }

    private fun gray(image: BufferedImage): DoubleArray {
        val rgb = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        return DoubleArray(rgb.size) {
            val color = rgb[it]
            0.299 * (color shr 16 and 255) + 0.587 * (color shr 8 and 255) + 0.114 * (color and 255)
        }
    }
}
