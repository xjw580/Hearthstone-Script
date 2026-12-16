package club.xiaojiawei.hs.vision.capture

import java.awt.image.BufferedImage
import java.io.IOException

/**
 * 接收外部画面并保存最新帧的独立像素
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
class ExternalFrameSource : FrameSource {
    private var latest: CapturedFrame? = null
    private var closed = false

    @Synchronized
    fun submit(sequence: Long, image: BufferedImage) {
        if (closed) throw IOException("外部画面来源已关闭")
        val copy = FramePixels.fromImage(image)
        latest?.close()
        latest = CapturedFrame(sequence, copy)
    }

    /**
     * 复制逐行排列的四通道像素；行跨度包含行尾填充字节。
     */
    @Synchronized
    fun submit(
        sequence: Long,
        width: Int,
        height: Int,
        pixels: ByteArray,
        format: PixelFormatEnum,
        rowPitch: Int = width * 4,
    ) {
        if (closed) throw IOException("外部画面来源已关闭")
        require(width > 0 && height > 0 && width.toLong() * height <= Int.MAX_VALUE) { "画面尺寸无效" }
        require(rowPitch.toLong() >= width.toLong() * 4) { "行跨度不足" }
        require((height - 1L) * rowPitch + width.toLong() * 4 <= pixels.size) { "像素数据不足" }
        val memory = com.sun.jna.Memory(width.toLong() * height * 4)
        try {
            for (y in 0 until height) memory.write(y.toLong() * width * 4, pixels, y * rowPitch, width * 4)
            val bytes = memory.getByteBuffer(0, memory.size())
            if (format == PixelFormatEnum.RGBA) {
                for (offset in 0 until bytes.capacity() step 4) {
                    val red = bytes.get(offset)
                    bytes.put(offset, bytes.get(offset + 2))
                    bytes.put(offset + 2, red)
                }
            }
            val image = FramePixels.owned(width, height, width * 4, bytes, memory::close)
            latest?.close()
            latest = CapturedFrame(sequence, image)
        } catch (failure: Throwable) {
            memory.close()
            throw failure
        }
    }

    @Synchronized
    override fun read(): CapturedFrame? {
        if (closed) throw IOException("外部画面来源已关闭")
        return latest.also { latest = null }
    }

    @Synchronized
    override fun close() {
        closed = true
        latest?.close()
        latest = null
    }
}

/**
 * 外部四通道像素的字节顺序
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
enum class PixelFormatEnum {
    BGRA,
    RGBA,
}
