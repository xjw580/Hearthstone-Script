package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.vision.capture.FramePixels
import nu.pattern.OpenCV
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.awt.image.BufferedImage

/**
 * 可跨帧复用的图像转换缓冲
 * @author 肖嘉威
 * @date 2026/11/10 10:43
 */
class VisionImage : AutoCloseable {
    private var image: BufferedImage? = null
    private var native: FramePixels? = null
    private var borrowed: Mat? = null
    private var originX = 0
    private var originY = 0
    private var closed = false
    private var pixelsReady = false
    private var gray8Ready = false
    private var gray32Ready = false
    private var pixels = IntArray(0)
    private var bytes = ByteArray(0)
    private var floats = FloatArray(0)
    private var rgb8: Mat? = null
    private var rgb32: Mat? = null
    private var converted8: Mat? = null
    private var converted32: Mat? = null

    var width: Int = 0
        private set
    var height: Int = 0
        private set

    /**
     * 借用图像区域，首次识别时才转换；下一次 update 或 close 前不得修改输入。
     * 缓冲不支持并发使用，更新后此前帧的转换结果失效。
     */
    fun update(
        image: BufferedImage, x: Int = 0, y: Int = 0,
        width: Int = image.width, height: Int = image.height
    ): VisionImage {
        check(!closed) { "图像缓冲已关闭" }
        require(
            x >= 0 && y >= 0 && width > 0 && height > 0 &&
                    x.toLong() + width <= image.width && y.toLong() + height <= image.height
        ) { "图像区域越界" }
        native?.close()
        native = null
        this.image = image
        borrowed = null
        originX = x
        originY = y
        this.width = width
        this.height = height
        pixelsReady = false
        gray8Ready = false
        gray32Ready = false
        return this
    }

    /**
     * 零复制借用 CV_8UC1 或 CV_32FC1 灰度矩阵，数值范围为 0～255。
     * 支持带行跨度的子矩阵；下一次 update 或 close 前不得修改或释放输入。
     * close 仅释放本对象的转换缓存，不释放借用矩阵。
     */
    fun update(gray: Mat): VisionImage {
        check(!closed) { "图像缓冲已关闭" }
        require(!gray.empty() && (gray.type() == CvType.CV_8UC1 || gray.type() == CvType.CV_32FC1)) {
            "输入必须是非空的 CV_8UC1 或 CV_32FC1 灰度矩阵"
        }
        native?.close()
        native = null
        image = null
        borrowed = gray
        width = gray.cols()
        height = gray.rows()
        pixelsReady = false
        gray8Ready = false
        gray32Ready = false
        return this
    }

    fun update(
        image: FramePixels, x: Int = 0, y: Int = 0,
        width: Int = image.width, height: Int = image.height
    ): VisionImage {
        check(!closed) { "图像缓冲已关闭" }
        require(
            x >= 0 && y >= 0 && width > 0 && height > 0 &&
                    x.toLong() + width <= image.width && y.toLong() + height <= image.height
        )
        val held = image.retain()
        native?.close()
        native = held
        this.image = null
        borrowed = null
        originX = x
        originY = y
        this.width = width
        this.height = height
        pixelsReady = false
        gray8Ready = false
        gray32Ready = false
        return this
    }

    private fun convertNative(output: Mat, floating: Boolean) {
        checkNotNull(native).withMat { full ->
            val area = full.submat(originY, originY + height, originX, originX + width)
            try {
                if (floating) {
                    val rgb = rgb32 ?: Mat().also { rgb32 = it }
                    area.convertTo(rgb, CvType.CV_32F)
                    Imgproc.cvtColor(rgb, output, Imgproc.COLOR_BGRA2GRAY)
                } else Imgproc.cvtColor(area, output, Imgproc.COLOR_BGRA2GRAY)
            } finally {
                area.release()
            }
        }
    }

    internal fun gray8(): Mat {
        checkReady()
        borrowed?.takeIf { it.type() == CvType.CV_8UC1 }?.let { return it }
        val output = converted8 ?: Mat().also { converted8 = it }
        if (!gray8Ready) {
            val source = borrowed
            if (native != null) {
                convertNative(output, false)
            } else if (source != null) {
                source.convertTo(output, CvType.CV_8UC1)
            } else {
                readPixels()
                val count = width * height
                if (bytes.size < count * 3) bytes = ByteArray(count * 3)
                for (i in 0 until count) {
                    val color = pixels[i]
                    bytes[i * 3] = (color shr 16).toByte()
                    bytes[i * 3 + 1] = (color shr 8).toByte()
                    bytes[i * 3 + 2] = color.toByte()
                }
                val rgb = rgb8 ?: Mat().also { rgb8 = it }
                rgb.create(height, width, CvType.CV_8UC3)
                rgb.put(0, 0, bytes)
                Imgproc.cvtColor(rgb, output, Imgproc.COLOR_RGB2GRAY)
            }
            gray8Ready = true
        }
        return output
    }

    internal fun gray32(): Mat {
        checkReady()
        borrowed?.takeIf { it.type() == CvType.CV_32FC1 }?.let { return it }
        val output = converted32 ?: Mat().also { converted32 = it }
        if (!gray32Ready) {
            val source = borrowed
            if (native != null) {
                convertNative(output, true)
            } else if (source != null) {
                source.convertTo(output, CvType.CV_32FC1)
            } else {
                readPixels()
                val count = width * height
                if (floats.size < count * 3) floats = FloatArray(count * 3)
                for (i in 0 until count) {
                    val color = pixels[i]
                    floats[i * 3] = (color shr 16 and 255).toFloat()
                    floats[i * 3 + 1] = (color shr 8 and 255).toFloat()
                    floats[i * 3 + 2] = (color and 255).toFloat()
                }
                val rgb = rgb32 ?: Mat().also { rgb32 = it }
                rgb.create(height, width, CvType.CV_32FC3)
                rgb.put(0, 0, floats)
                Imgproc.cvtColor(rgb, output, Imgproc.COLOR_RGB2GRAY)
            }
            gray32Ready = true
        }
        return output
    }

    private fun checkReady() {
        check(!closed) { "图像缓冲已关闭" }
        check(image != null || borrowed != null || native != null) { "图像缓冲尚未设置输入" }
        OpenCV.loadLocally()
    }

    private fun readPixels() {
        if (pixelsReady) return
        if (pixels.size < width * height) pixels = IntArray(width * height)
        image!!.getRGB(originX, originY, width, height, pixels, 0, width)
        pixelsReady = true
    }

    fun clearInput() {
        native?.close()
        native = null
        image = null
        borrowed = null
    }

    override fun close() {
        if (closed) return
        closed = true
        native?.close()
        native = null
        image = null
        borrowed = null
        rgb8?.release()
        rgb32?.release()
        converted8?.release()
        converted32?.release()
        pixels = IntArray(0)
        bytes = ByteArray(0)
        floats = FloatArray(0)
    }
}
