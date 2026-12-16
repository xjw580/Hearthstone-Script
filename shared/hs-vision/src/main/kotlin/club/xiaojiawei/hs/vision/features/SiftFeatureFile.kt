package club.xiaojiawei.hs.vision.features

import org.opencv.core.CvType
import org.opencv.core.KeyPoint
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException

const val SIFT_FEATURES_MAGIC = 0x48534146
const val SIFT_FEATURES_FORMAT = 1

private val cardIdPattern = Regex("[A-Za-z0-9_]+")

fun cardArtworkFeaturePath(cardId: String): String {
    if (!cardIdPattern.matches(cardId)) throw IOException("无效的卡牌 ID：$cardId")
    return "card-artwork/bin/$cardId.bin"
}

/**
 * 将原画特征缓存解码至调用方持有的矩阵。
 * @author 肖嘉威
 * @date 2026/11/26 15:44
 */
fun readSiftFeatures(bytes: ByteArray, name: String, points: MatOfKeyPoint, descriptors: Mat) {
    DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        if (input.readInt() != SIFT_FEATURES_MAGIC || input.readInt() != SIFT_FEATURES_FORMAT)
            throw IOException("不支持的图像特征缓存：$name")
        val count = input.readInt()
        if (count < 0 || count.toLong() * (28 + 128 * 4) != input.available().toLong())
            throw IOException("无效的图像特征长度：$name")
        points.fromArray(*Array(count) {
            KeyPoint(
                input.readFloat(), input.readFloat(), input.readFloat(),
                input.readFloat(), input.readFloat(), input.readInt(), input.readInt()
            )
        })
        if (count > 0) {
            descriptors.create(count, 128, CvType.CV_32FC1)
            descriptors.put(0, 0, FloatArray(count * 128) { input.readFloat() })
        }
    }
}
