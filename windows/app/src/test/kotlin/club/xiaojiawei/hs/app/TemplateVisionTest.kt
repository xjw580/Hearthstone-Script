package club.xiaojiawei.hs.app

import club.xiaojiawei.hs.app.consts.TESS_DATA_PATH
import club.xiaojiawei.hs.vision.*
import club.xiaojiawei.hs.vision.ocr.TesseractOcr
import club.xiaojiawei.hs.vision.ocr.TesseractOptions
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.*

/**
 * 公开图形样本与受信任截图的模板定位和文字回归
 * @author 肖嘉威
 * @date 2026/12/16 00:13
 */
class TemplateVisionTest {
    private val masks = checkNotNull(javaClass.getResource("/vision/markers.txt")).readText().trim().lines().associate {
        val (page, data) = it.split(" ")
        page to data.chunked(2).flatMap { row -> (7 downTo 0).map { (row.toInt(16) shr it) and 1 } }
    }
    private val templates = masks.mapValues { (_, pixels) ->
        val mean = pixels.average()
        ImageTemplates(listOf(Template(64, 8, 8, DoubleArray(64) { pixels[it] - mean })), 1f)
    }

    @TestFactory
    fun publicMarkers(): List<DynamicTest> = masks.flatMap { (page, pixels) ->
        listOf("center", "offset", "wide", "blank", "occluded", "blur").map { mode ->
            DynamicTest.dynamicTest("public VIS-01..03 $page $mode") {
                val scale = if (mode == "wide") 2 else 1
                val width = if (mode == "wide") 224 else 96
                val height = 64 * scale
                val dx = if (mode == "offset") -6 else if (mode == "wide") 4 else 0
                val dy = if (mode == "offset") 5 else 0
                val frame = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until 8 * scale) for (x in 0 until 8 * scale) {
                    val i = y / scale * 8 + x / scale
                    val value = when (mode) {
                        "blank" -> 0
                        "occluded" -> if (y < 6) 0 else pixels[i] * 255
                        "blur" -> (pixels[i] + pixels[(i + 1) % 64] + pixels[(i + 8) % 64]) * 85
                        else -> pixels[i] * 255
                    }
                    frame.setRGB(width / 2 + (dx - 4) * scale + x, height / 2 + (dy - 4) * scale + y, value * 0x010101)
                }
                val radius = 4.0 * scale / width
                val rect = NormalizedRect(-radius, radius, -0.0625, 0.0625)
                val hits = templates.mapValues { ImageTemplateMatcher.detect(frame, rect, it.value, 0.99).getOrThrow() }
                    .filterValues { it.matched }
                if (mode in setOf("blank", "occluded", "blur")) assertTrue(hits.isEmpty(), hits.toString())
                else {
                    assertEquals(setOf(page), hits.keys)
                    assertEquals(dx, hits.getValue(page).offsetX)
                    assertEquals(dy, hits.getValue(page).offsetY)
                }
            }
        }
    }

    @Test
    fun vis04RejectsMissingCorruptAndClippedTemplates(@TempDir dir: Path) {
        val path = dir.resolve("VIS-04.mt")
        assertTrue(ImageTemplateMatcher.load(path).isFailure)
        path.toFile().writeBytes(ByteArray(32))
        assertTrue(ImageTemplateMatcher.load(path).isFailure)
        val frame = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val rect = NormalizedRect(-0.5, 0.0, -0.25, 0.25)
        assertTrue(ImageTemplateMatcher.detect(frame, rect, templates.getValue("hub"), 0.9).isFailure)
    }

}

class PrivateVisionTest {
    data class Target(
        val page: String, val template: String, val rect: NormalizedRect, val threshold: Double,
        val dx: Int = 0, val dy: Int = 0, val tolerance: Int = 0
    )

    data class Sample(
        val image: String, val width: Int, val height: Int, val window: List<Int>,
        val expected: String?, val candidates: List<Target>, val ocr: List<Int>? = null, val text: String? = null
    )

    @TestFactory
    fun privateFrames(): List<DynamicTest> {
        val root = Path.of(checkNotNull(System.getProperty("vision.samples")?.takeIf { it.isNotBlank() }) {
            "需要 HS_VISION_SAMPLES"
        })
        require(root.isAbsolute) { "私有样本目录需要绝对路径" }
        val samples = jacksonObjectMapper().readValue<List<Sample>>(root.resolve("samples.json").toFile())
        require(samples.isNotEmpty() && samples.any { it.expected != null } && samples.any { it.expected == null })
        return samples.mapIndexed { index, sample ->
            DynamicTest.dynamicTest("private VIS-${index + 1}") {
                val frame = ImageIO.read(root.resolve(sample.image).toFile())
                assertEquals(sample.width, frame.width)
                assertEquals(sample.height, frame.height)
                val window = frame.crop(sample.window)
                require(sample.candidates.isNotEmpty())
                val hits = sample.candidates.filter { target ->
                    val result = ImageTemplateMatcher.detect(
                        window,
                        target.rect,
                        root.resolve(target.template),
                        target.threshold
                    ).getOrThrow()
                    if (result.matched) {
                        assertTrue(abs(result.offsetX - target.dx) <= target.tolerance)
                        assertTrue(abs(result.offsetY - target.dy) <= target.tolerance)
                    }
                    result.matched
                }
                assertEquals(listOfNotNull(sample.expected), hits.map { it.page })
                sample.ocr?.let {
                    val reader = TesseractOcr(TesseractOptions(Path.of(TESS_DATA_PATH), "chi_sim"))
                    assertTrue(
                        reader.doOCR(window.crop(it)).getOrThrow().trim() == requireNotNull(sample.text),
                        "OCR 识别差异"
                    )
                }
            }
        }
    }

    private fun BufferedImage.crop(bounds: List<Int>) = getSubimage(bounds[0], bounds[1], bounds[2], bounds[3])
}
