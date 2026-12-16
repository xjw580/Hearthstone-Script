package club.xiaojiawei.hs.vision.ocr

import club.xiaojiawei.hs.vision.capture.FramePixels
import net.sourceforge.tess4j.ITesseract
import net.sourceforge.tess4j.Tesseract
import net.sourceforge.tess4j.TesseractException
import java.awt.image.BufferedImage

/**
 * 支持图像诊断回调的 Tesseract 识别器
 * @author 肖嘉威
 * @date 2026/11/10 00:23
 */
class TesseractOcr internal constructor(
    private val engine: ITesseract,
    options: TesseractOptions,
    private val diagnosticsEnabled: () -> Boolean = { true },
    private val diagnostic: ((BufferedImage, String) -> Unit)? = null,
) {
    constructor(options: TesseractOptions, diagnostic: ((BufferedImage, String) -> Unit)? = null) :
            this(Tesseract(), options, { true }, diagnostic)

    constructor(
        options: TesseractOptions,
        diagnosticsEnabled: () -> Boolean,
        diagnostic: (BufferedImage, String) -> Unit
    ) :
            this(Tesseract(), options, diagnosticsEnabled, diagnostic)

    init {
        engine.setDatapath(options.dataPath.toString())
        engine.setLanguage(options.language)
        options.pageSegMode?.let(engine::setPageSegMode)
        engine.setOcrEngineMode(options.engineMode)
        options.variables.forEach(engine::setVariable)
    }

    /**
     * 借用输入图像并返回文本；未识别到文字时成功返回空字符串。
     * 同一实例不得并发使用；诊断回调异常直接传播。
     */
    fun doOCR(image: BufferedImage, desc: String = ""): Result<String> {
        diagnostic?.invoke(image, desc)
        return try {
            Result.success(engine.doOCR(image))
        } catch (failure: TesseractException) {
            Result.failure(failure)
        } catch (failure: UnsatisfiedLinkError) {
            Result.failure(failure)
        }
    }

    fun doOCR(image: FramePixels, desc: String = ""): Result<String> {
        if (diagnostic != null && diagnosticsEnabled()) diagnostic.invoke(image.toBufferedImage(), desc)
        return try {
            image.withMat { source ->
                val rgb = org.opencv.core.Mat()
                try {
                    org.opencv.imgproc.Imgproc.cvtColor(source, rgb, org.opencv.imgproc.Imgproc.COLOR_BGRA2RGB)
                    val bytes = com.sun.jna.Pointer(rgb.dataAddr()).getByteBuffer(0, rgb.total() * rgb.elemSize())
                    Result.success(engine.doOCR(image.width, image.height, bytes, 24, null, null))
                } finally {
                    rgb.release()
                }
            }
        } catch (failure: TesseractException) {
            Result.failure(failure)
        } catch (failure: UnsatisfiedLinkError) {
            Result.failure(failure)
        }
    }

}
