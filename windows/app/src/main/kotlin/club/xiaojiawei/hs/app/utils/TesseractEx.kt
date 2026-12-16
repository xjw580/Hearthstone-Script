package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.consts.ROOT_PATH
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.vision.capture.FramePixels
import club.xiaojiawei.hs.vision.ocr.TesseractOcr
import club.xiaojiawei.hs.vision.ocr.TesseractOptions
import java.awt.image.BufferedImage
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.*
import javax.imageio.ImageIO
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists

/**
 * @author 肖嘉威
 * @date 2025/8/25 10:57
 */
class TesseractEx(options: TesseractOptions) {
    private val ocr = TesseractOcr(options, { ConfigUtil.getBoolean(ConfigEnum.SAVE_OCR_IMG) }) { p0, desc ->
        if (ConfigUtil.getBoolean(ConfigEnum.SAVE_OCR_IMG)) {
            val ocrPath = Path(ROOT_PATH, "ocr_res")
            if (!ocrPath.exists()) {
                ocrPath.createDirectories()
            }
            ocrPath.toFile().listFiles()?.let {
                if (it.size > 20) {
                    FileUtil.clearDirectory(ocrPath.toFile())
                }
            }
            p0.let {
                val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss"))
                val ocrPath = ocrPath.resolve("${time}_${desc}_${UUID.randomUUID()}.png").toFile()
                ImageIO.write(it, "png", ocrPath)
            }
        }
    }

    fun doOCR(image: FramePixels, desc: String = ""): String = ocr.doOCR(image, desc).getOrThrow()

    fun doOCR(image: BufferedImage, desc: String = ""): String = ocr.doOCR(image, desc).getOrThrow()
}
