package club.xiaojiawei.hs.vision.capture

import com.sun.jna.Memory
import nu.pattern.OpenCV
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.lang.ref.Cleaner
import java.lang.ref.Reference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 显式持有的只读 BGRA 原生像素
 * @author 肖嘉威
 * @date 2026/11/17 00:07
 */
class FramePixels private constructor(
    val width: Int,
    val height: Int,
    val rowPitch: Int,
    private val storage: Storage,
) : AutoCloseable {
    private class Storage(val buffer: ByteBuffer, val release: () -> Unit) {
        val references = AtomicInteger(1)
        val identity = Any()
    }

    private class Releaser(private val storage: Storage) : Runnable {
        val closed = AtomicBoolean()
        override fun run() {
            if (closed.compareAndSet(false, true) && storage.references.decrementAndGet() == 0) storage.release()
        }
    }

    private val reference = Releaser(storage)
    private val cleanable = cleaner.register(this, reference)

    internal val identity: Any get() = storage.identity

    @Synchronized
    fun retain(): FramePixels {
        checkOpen()
        storage.references.incrementAndGet()
        try {
            return FramePixels(width, height, rowPitch, storage)
        } catch (failure: Throwable) {
            storage.references.decrementAndGet()
            throw failure
        }
    }

    /**
     * 借用只读内存视图；使用期间必须持有本帧，不得与本引用的 close 并发。
     */
    fun buffer(): ByteBuffer {
        checkOpen()
        return storage.buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
    }

    /**
     * 在回调期间持有像素；矩阵及其子视图不得修改输入或逃逸到回调之外。
     */
    fun <T> withMat(action: (Mat) -> T): T = retain().use { held ->
        OpenCV.loadLocally()
        val matrix = Mat(height, width, CvType.CV_8UC4, held.buffer(), rowPitch.toLong())
        try {
            action(matrix)
        } finally {
            matrix.release()
        }
    }

    fun getRGB(x: Int, y: Int): Int {
        checkOpen()
        require(x in 0 until width && y in 0 until height) { "像素坐标越界" }
        try {
            return storage.buffer.getInt(y * rowPitch + x * 4)
        } finally {
            Reference.reachabilityFence(this)
        }
    }

    fun getRGB(x: Int, y: Int, width: Int, height: Int, target: IntArray?, offset: Int, stride: Int): IntArray {
        require(
            x >= 0 && y >= 0 && width > 0 && height > 0 &&
                    x.toLong() + width <= this.width && y.toLong() + height <= this.height
        )
        require(offset >= 0 && stride >= width)
        val count = offset.toLong() + (height - 1L) * stride + width
        require(count <= Int.MAX_VALUE)
        val result = target ?: IntArray(count.toInt())
        require(result.size >= count)
        val bytes = buffer()
        try {
            for (row in 0 until height) {
                bytes.position((y + row) * rowPitch + x * 4)
                bytes.slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(result, offset + row * stride, width)
            }
            return result
        } finally {
            Reference.reachabilityFence(this)
        }
    }

    fun toBufferedImage(): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        getRGB(0, 0, width, height, (image.raster.dataBuffer as DataBufferInt).data, 0, width)
        return image
    }

    fun crop(x: Int, y: Int, width: Int, height: Int): FramePixels {
        require(
            x >= 0 && y >= 0 && width > 0 && height > 0 &&
                    x.toLong() + width <= this.width && y.toLong() + height <= this.height
        )
        val held = retain()
        try {
            val bytes = held.buffer().position(y * rowPitch + x * 4).slice()
            return owned(width, height, rowPitch, bytes, held::close)
        } catch (failure: Throwable) {
            held.close()
            throw failure
        }
    }

    private fun checkOpen() = check(!reference.closed.get()) { "画面像素已释放" }

    @Synchronized
    override fun close() = cleanable.clean()

    companion object {
        private val cleaner = Cleaner.create()

        /**
         * 接管原生缓冲；成功返回后，最后一个引用释放时调用 release。
         */
        fun owned(width: Int, height: Int, rowPitch: Int, buffer: ByteBuffer, release: () -> Unit): FramePixels {
            val size = (height - 1L) * rowPitch + width.toLong() * 4
            require(
                width > 0 && height > 0 && rowPitch >= width.toLong() * 4 &&
                        size in 1..Int.MAX_VALUE.toLong() && buffer.isDirect && buffer.remaining() >= size
            ) { "原生像素尺寸或缓冲无效" }
            val view = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
            return FramePixels(width, height, rowPitch, Storage(view, release))
        }

        fun copyOf(width: Int, height: Int, rowPitch: Int, buffer: ByteBuffer): FramePixels {
            val size = width.toLong() * height * 4
            require(width > 0 && height > 0 && size <= Int.MAX_VALUE && rowPitch >= width.toLong() * 4)
            require(buffer.remaining().toLong() >= (height - 1L) * rowPitch + width.toLong() * 4)
            val memory = Memory(size)
            try {
                val output = memory.getByteBuffer(0, size)
                val input = buffer.slice()
                for (row in 0 until height) {
                    input.limit(row * rowPitch + width * 4).position(row * rowPitch)
                    output.put(input)
                }
                output.flip()
                return owned(width, height, width * 4, output, memory::close)
            } catch (failure: Throwable) {
                memory.close()
                throw failure
            }
        }

        fun fromImage(image: BufferedImage): FramePixels {
            val size = image.width.toLong() * image.height * 4
            require(size <= Int.MAX_VALUE)
            val memory = Memory(size)
            try {
                val output = memory.getByteBuffer(0, size).order(ByteOrder.LITTLE_ENDIAN)
                val row = IntArray(image.width)
                val ints = output.asIntBuffer()
                for (y in 0 until image.height) {
                    image.getRGB(0, y, image.width, 1, row, 0, image.width)
                    ints.put(row)
                }
                return owned(image.width, image.height, image.width * 4, output, memory::close)
            } catch (failure: Throwable) {
                memory.close()
                throw failure
            }
        }
    }
}
