package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.vision.features.SiftExtractionSpec
import club.xiaojiawei.hs.vision.features.SiftFeatures
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import java.nio.file.Files
import java.nio.file.Path

/**
 * 按卡牌保存和复用原画特征
 * @author 肖嘉威
 * @date 2026/10/28 16:59
 */
class CardArtworkFeatures private constructor(private val features: SiftFeatures) : AutoCloseable {
    internal val points: MatOfKeyPoint get() = features.points
    internal val descriptors: Mat get() = features.descriptors

    fun save(path: Path) {
        features.save(path).getOrThrow()
    }

    override fun close() = features.close()

    companion object {
        private val extraction = SiftExtractionSpec(maxDimension = 600)

        fun fromImage(path: Path): CardArtworkFeatures =
            CardArtworkFeatures(SiftFeatures.fromImage(path, extraction).getOrThrow())

        fun fromImage(image: ByteArray): CardArtworkFeatures =
            CardArtworkFeatures(SiftFeatures.fromImage(image, extraction).getOrThrow())

        fun load(path: Path): CardArtworkFeatures = CardArtworkFeatures(SiftFeatures.load(path).getOrThrow())

        internal fun extract(path: Path, points: MatOfKeyPoint, descriptors: Mat) =
            SiftFeatures.extract(Files.readAllBytes(path), points, descriptors, extraction).getOrThrow()
    }
}
