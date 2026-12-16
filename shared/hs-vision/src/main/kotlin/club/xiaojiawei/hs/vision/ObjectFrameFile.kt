package club.xiaojiawei.hs.vision

import org.opencv.core.CvType
import org.opencv.core.KeyPoint
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException

const val OBJECT_FRAME_MAGIC = 0x48534244
const val OBJECT_FRAME_FORMAT = 1
const val OBJECT_FRAME_HEIGHT = 1080

/**
 * 将对象边框模板和可选原画特征解码至调用方持有的矩阵。
 * @author 肖嘉威
 * @date 2026/11/26 15:46
 */
fun readObjectFrames(
    bytes: ByteArray, name: String, frames: MutableList<Mat>, points: MatOfKeyPoint, descriptors: Mat,
) {
    DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        if (input.readInt() != OBJECT_FRAME_MAGIC || input.readInt() != OBJECT_FRAME_FORMAT ||
            input.readInt() != OBJECT_FRAME_HEIGHT
        ) throw IOException("不支持的战场模板缓存：$name")
        val frameCount = input.readInt()
        if (frameCount <= 0 || frameCount > input.available() / 9) {
            throw IOException("无效的边框模板数量")
        }
        repeat(frameCount) {
            val rows = input.readInt()
            val cols = input.readInt()
            val size = rows.toLong() * cols
            if (rows <= 0 || cols <= 0 || size > input.available()) {
                throw IOException("无效的边框模板尺寸")
            }
            val pixels = ByteArray(size.toInt())
            input.readFully(pixels)
            val frame = Mat(rows, cols, CvType.CV_8UC1)
            frames += frame
            frame.put(0, 0, pixels)
        }
        val count = input.readInt()
        if (count < 0 || count.toLong() * (28 + 128 * 4) != input.available().toLong()) {
            throw IOException("无效的 SIFT 特征数据长度")
        }
        if (count > 0) {
            points.fromArray(*Array(count) {
                KeyPoint(
                    input.readFloat(), input.readFloat(), input.readFloat(),
                    input.readFloat(), input.readFloat(), input.readInt(), input.readInt()
                )
            })
            val values = FloatArray(count * 128) { input.readFloat() }
            descriptors.create(count, 128, CvType.CV_32FC1)
            descriptors.put(0, 0, values)
        }
    }
}
