package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.dll.CaptureReader
import java.awt.image.BufferedImage
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * @author 肖嘉威
 * @date 2025/8/20 11:54
 */
class FrameReader : Closeable {
    private var nativeHandle: Long = 0
    private var frameBuffer: ByteBuffer? = null
    private var isInitialized = false

    fun initialize(): Boolean {
        nativeHandle = CaptureReader.nativeInit()
        if (nativeHandle != 0L) {
            isInitialized = true
            return true
        }
        return false
    }

    fun tryReadFrame(): FrameData? {
        if (!isInitialized) return null

        val frameInfo = CaptureReader.nativeGetFrameInfo(nativeHandle) ?: return null
        val width = frameInfo[0]
        val height = frameInfo[1]
        val frameCounter = frameInfo[2]

        if (width <= 0 || height <= 0) return null

        val bufferSize = width * height * 4

        // 复用或创建缓冲区
        if (frameBuffer == null || frameBuffer!!.capacity() < bufferSize) {
            frameBuffer = ByteBuffer.allocateDirect(bufferSize).apply {
                order(ByteOrder.nativeOrder())
            }
        }

        frameBuffer?.clear()

        if (CaptureReader.nativeTryRead(nativeHandle, frameBuffer!!)) {
            return FrameData(
                buffer = frameBuffer!!,
                width = width,
                height = height,
                frameCounter = frameCounter,
                format = frameInfo[3]
            )
        }

        return null
    }

    fun waitForFrame(timeoutMs: Int = 1000): FrameData? {
        if (!isInitialized) return null

        val frameInfo = CaptureReader.nativeGetFrameInfo(nativeHandle) ?: return null
        val width = frameInfo[0]
        val height = frameInfo[1]

        if (width <= 0 || height <= 0) return null

        val bufferSize = width * height * 4

        if (frameBuffer == null || frameBuffer!!.capacity() < bufferSize) {
            frameBuffer = ByteBuffer.allocateDirect(bufferSize).apply {
                order(ByteOrder.nativeOrder())
            }
        }

        frameBuffer?.clear()

        if (CaptureReader.nativeWaitAndRead(nativeHandle, frameBuffer!!, timeoutMs)) {
            val updatedInfo = CaptureReader.nativeGetFrameInfo(nativeHandle) ?: return null
            return FrameData(
                buffer = frameBuffer!!,
                width = updatedInfo[0],
                height = updatedInfo[1],
                frameCounter = updatedInfo[2],
                format = updatedInfo[3]
            )
        }

        return null
    }

    fun waitForNewFrame(timeoutMs: Int = 1000): FrameData? {
        if (!isInitialized) return null

        try {
            val frameInfo = CaptureReader.nativeGetFrameInfo(nativeHandle) ?: return null
            val width = frameInfo[0]
            val height = frameInfo[1]

            if (width <= 0 || height <= 0) return null

            val bufferSize = width * height * 4

            if (frameBuffer == null || frameBuffer!!.capacity() < bufferSize) {
                frameBuffer = ByteBuffer.allocateDirect(bufferSize).apply {
                    order(ByteOrder.nativeOrder())
                }
            }

            frameBuffer?.clear()

            if (CaptureReader.nativeWaitForNewFrame(nativeHandle, frameBuffer!!, timeoutMs)) {
                val updatedInfo = CaptureReader.nativeGetFrameInfo(nativeHandle) ?: return null
                return FrameData(
                    buffer = frameBuffer!!,
                    width = updatedInfo[0],
                    height = updatedInfo[1],
                    frameCounter = updatedInfo[2],
                    format = updatedInfo[3]
                )
            }

            return null

        } catch (e: Exception) {
            log.info (e){ "Exception in waitForNewFrame" }
            return null
        }
    }

    /**
     * 获取读取器统计信息
     */
    fun getStats(): ReaderStats? {
        if (!isInitialized) return null

        val stats = CaptureReader.nativeGetStats(nativeHandle) ?: return null
        return ReaderStats(
            framesWritten = stats[0],
            framesDropped = stats[1],
            readerCount = stats[2],
            version = stats[3]
        )
    }

    /**
     * 检查写入端是否活跃
     */
    fun isWriterActive(): Boolean {
        if (!isInitialized) return false
        val frameInfo = CaptureReader.nativeGetFrameInfo(nativeHandle) ?: return false
        return frameInfo[5] > 0 // dataReady flag
    }

    override fun close() {
        destroy()
    }

    fun destroy() {
        if (isInitialized) {
            CaptureReader.nativeDestroy(nativeHandle)
            isInitialized = false
            nativeHandle = 0
            frameBuffer = null
        }
    }
}

// 帧数据类
data class FrameData(
    val buffer: ByteBuffer, // JNI 输出的 BGRA 字节，与写入端格式无关
    val width: Int,
    val height: Int,
    val frameCounter: Int, // 帧计数器
    val format: Int // 写入端的像素格式(0=ARGB, 1=ABGR)
) {

    fun toBufferedImage(): BufferedImage {
        return buffer.toBufferedImage(width, height)
    }

    /**
     * JNI 已将写入端的两种格式统一为 BGRA 字节；按小端读取 ARGB 像素。
     * pixels 可直接传入目标图片的像素数组。
     */
    fun toArgbArray(pixels: IntArray = IntArray(width * height)): IntArray? {
        if (format != 0 && format != 1) return null
        buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { rewind() }.asIntBuffer()
            .get(pixels, 0, width * height)
        return pixels
    }

    fun toAbgrArray(): IntArray? {
        val pixels = toArgbArray() ?: return null
        for (i in pixels.indices) {
            val argb = pixels[i]
            pixels[i] = (argb and 0xFF00FF00.toInt()) or
                    ((argb and 0x00FF0000) ushr 16) or
                    ((argb and 0x000000FF) shl 16)
        }
        return pixels
    }
}

// 统计信息类
data class ReaderStats(
    val framesWritten: Int, // 已写入帧数
    val framesDropped: Int, // 丢弃帧数
    val readerCount: Int, // 当前读取进程数量
    val version: Int, // 版本号
)
