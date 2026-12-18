package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.vision.collectPixelRegions
import club.xiaojiawei.hs.app.service.DisplayVisualRegionService
import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.plugin.DesktopGameLayout
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardRowEnum
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.vision.OBJECT_FRAME_HEIGHT
import club.xiaojiawei.hs.vision.ObjectFrameRecognition
import club.xiaojiawei.hs.vision.RotatedRegionImage
import club.xiaojiawei.hs.vision.readObjectFrames
import club.xiaojiawei.hs.vision.OpenClTemplateMatcher
import club.xiaojiawei.hs.vision.capture.FramePixels
import club.xiaojiawei.hs.vision.features.SiftMatcher
import club.xiaojiawei.hs.vision.features.SiftMatching.ArtworkRegion
import nu.pattern.OpenCV
import org.opencv.core.*
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 战场随从计数、卡牌识别及模板缓存工具
 * @author 肖嘉威
 * @date 2026/10/28 12:26
 */
class BattlefieldDetector private constructor(
    private val frames: List<Mat>,
    private val artPoints: MatOfKeyPoint,
    private val artDescriptors: Mat,
    useOpenCl: Boolean,
    maskRegions: List<List<MaskRegion>>?,
    private val visualLayout: VisualLayoutEnum,
) : AutoCloseable {
    private val frameMatcher = FrameMatcher(frames, useOpenCl, maskRegions)
    private val sift = SiftMatcher()
    private var closed = false

    /**
     * 候选随从位置。
     */
    data class Detection(
        /**
         * 归一化截图中的像素区域。
         */
        val rect: Rect,
        /**
         * 边框匹配分数。
         */
        val score: Double,
        val angleDegrees: Double = 0.0,
    ) {
        internal val region get() = PixelRect(rect.x, rect.y, rect.x + rect.width, rect.y + rect.height, angleDegrees)
    }

    /**
     * 模板矩形内部 0～1 坐标的结构匹配区域。
     */
    data class MaskRegion(
        val left: Double, val right: Double, val top: Double, val bottom: Double, val angleDegrees: Double = 0.0,
    )

    /**
     * 高度为 1080 的归一化截图中的内点中心，整数坐标对应像素中心。
     */
    data class InlierCenter(val x: Double, val y: Double)

    /**
     * 指定卡牌的识别结果。
     */
    data class CardMatch(
        /**
         * 是否满足特征匹配及几何校验条件；false 表示未确认。
         */
        val matched: Boolean,
        /**
         * 通过距离比筛选、去重后的匹配点数。
         */
        val matches: Int,
        /**
         * 通过几何校验的点数。
         */
        val inliers: Int,
        /**
         * RANSAC 有效内点的坐标中位数；没有有效内点时为 null。
         */
        val inlierCenter: InlierCenter? = null,
    )

    /**
     * 检测结果；位置对应高度为 1080 的归一化截图，耗时单位为毫秒。
     */
    data class Result(
        val enemy: List<Detection>,
        val friendly: List<Detection>,
        val card: CardMatch?,
        val countMs: Double,
        val cardMs: Double,
    )

    /**
     * 使用已准备的模板检测截图；不指定目标区域时只进行随从计数。
     */
    fun detect(imagePath: Path, targetRect: GameRect? = null): Result {
        check(!closed) { "检测器已关闭" }
        return detectNormalized(readNormalized(imagePath), targetRect)
    }

    /**
     * 检测内存中的完整客户区画面。
     */
    fun detect(
        image: BufferedImage,
        targetRect: GameRect? = null,
        artwork: CardArtworkFeatures? = null,
        frameThreshold: Double = FRAME_THRESHOLD,
    ): Result {
        check(!closed) { "检测器已关闭" }
        val rgb = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val pixels = ByteArray(rgb.size * 3)
        rgb.forEachIndexed { i, color ->
            pixels[i * 3] = (color shr 16).toByte()
            pixels[i * 3 + 1] = (color shr 8).toByte()
            pixels[i * 3 + 2] = color.toByte()
        }
        val source = Mat(image.height, image.width, CvType.CV_8UC3)
        val gray = Mat()
        try {
            source.put(0, 0, pixels)
            Imgproc.cvtColor(source, gray, Imgproc.COLOR_RGB2GRAY)
            return detectNormalized(normalize(gray), targetRect, artwork, frameThreshold)
        } finally {
            gray.release()
            source.release()
        }
    }

    val hasCardTemplate: Boolean get() = !artDescriptors.empty()

    private fun detectNormalized(
        image: Mat,
        targetRect: GameRect?,
        artwork: CardArtworkFeatures? = null,
        frameThreshold: Double = FRAME_THRESHOLD,
    ): Result {
        try {
            val result = detectRows(image, frameThreshold, false)
            val cardStart = System.nanoTime()
            val points = artwork?.points ?: artPoints
            val descriptors = artwork?.descriptors ?: artDescriptors
            val card = if (targetRect == null || descriptors.empty()) null else
                matchCard(image, targetRect, sift, points, descriptors)
            return result.copy(card = card, cardMs = (System.nanoTime() - cardStart) / 1_000_000.0)
        } finally {
            image.release()
        }
    }

    /**
     * 在检测器有效期间借用只读参考矩阵，回调不得保留或释放矩阵。
     */
    internal fun withReferenceData(read: (List<Mat>, MatOfKeyPoint, Mat) -> Unit) {
        check(!closed) { "检测器已关闭" }
        read(frames, artPoints, artDescriptors)
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            frameMatcher.close()
        } finally {
            sift.close()
            frames.forEach(Mat::release)
            artPoints.release()
            artDescriptors.release()
        }
    }

    /**
     * 同一帧共享灰度预处理。
     */
    class ArtworkFrame internal constructor(internal val image: Mat) : AutoCloseable {
        private var closed = false
        internal val coordinates = CoordinateTransform.content(PixelRect(0, 0, image.cols(), image.rows()))

        internal fun checkOpen() {
            check(!closed) { "画面已关闭" }
        }

        override fun close() {
            if (closed) return
            closed = true
            image.release()
        }
    }

    /**
     * 复用颜色转换缓冲，为每次采集保留独立的灰度画面。
     */
    class ArtworkFramePreparer(private val normalizeHeight: Boolean = true) : AutoCloseable {
        init {
            OpenCV.loadLocally()
        }

        private val source = Mat()
        private val gray = Mat()
        private var rgb = IntArray(0)
        private var pixels = ByteArray(0)
        private var closed = false

        fun prepare(image: BufferedImage): ArtworkFrame {
            check(!closed) { "画面预处理器已关闭" }
            val count = image.width * image.height
            if (rgb.size < count) {
                rgb = IntArray(count)
                pixels = ByteArray(count * 3)
            }
            if (image.type == BufferedImage.TYPE_INT_RGB || image.type == BufferedImage.TYPE_INT_ARGB) {
                image.raster.getDataElements(0, 0, image.width, image.height, rgb)
            } else {
                image.getRGB(0, 0, image.width, image.height, rgb, 0, image.width)
            }
            for (index in 0 until count) {
                val color = rgb[index]
                pixels[index * 3] = (color shr 16).toByte()
                pixels[index * 3 + 1] = (color shr 8).toByte()
                pixels[index * 3 + 2] = color.toByte()
            }
            source.create(image.height, image.width, CvType.CV_8UC3)
            source.put(0, 0, pixels, 0, count * 3)
            Imgproc.cvtColor(source, gray, Imgproc.COLOR_RGB2GRAY)
            return ArtworkFrame(if (normalizeHeight) normalize(gray) else gray.clone())
        }

        fun prepare(image: FramePixels): ArtworkFrame {
            check(!closed) { "画面预处理器已关闭" }
            image.withMat { Imgproc.cvtColor(it, gray, Imgproc.COLOR_BGRA2GRAY) }
            return ArtworkFrame(if (normalizeHeight) normalize(gray) else gray.clone())
        }

        override fun close() {
            if (closed) return
            closed = true
            source.release()
            gray.release()
            rgb = IntArray(0)
            pixels = ByteArray(0)
        }
    }

    /**
     * 随观察服务或模板库长期复用的头像特征匹配器。
     */
    class ArtworkMatcher : AutoCloseable {
        private val siftDelegate = lazy { SiftMatcher() }
        private val sift by siftDelegate
        private var closed = false

        fun matches(frame: ArtworkFrame, rect: GameRect, artwork: CardArtworkFeatures): CardMatch {
            check(!closed) { "头像特征匹配器已关闭" }
            frame.checkOpen()
            return matchCard(frame.image, rect, sift, artwork.points, artwork.descriptors)
        }

        fun matches(
            frame: ArtworkFrame, region: ArtworkRegion, sourceWidth: Int, sourceHeight: Int, artwork: CardArtworkFeatures,
        ): CardMatch {
            check(!closed) { "头像特征匹配器已关闭" }
            frame.checkOpen()
            val image = frame.image
            val area = region.bounds
            val sx = image.cols().toDouble() / sourceWidth
            val sy = image.rows().toDouble() / sourceHeight
            val rect = PixelRect(
                (area.left * sx).roundToInt(), (area.top * sy).roundToInt(),
                (area.right * sx).roundToInt(), (area.bottom * sy).roundToInt(), area.angleDegrees,
            )
            if (rect.width <= 0 || rect.height <= 0) return CardMatch(false, 0, 0)
            val crop = image.submat(rect.cvRect())
            try {
                val match = sift.matchArtwork(crop, region, artwork.points, artwork.descriptors).getOrThrow()
                return CardMatch(match.matched, match.matches, match.inliers, match.inlierCenter?.let {
                    InlierCenter((it.x + 0.5) * sx - 0.5, (it.y + 0.5) * sy - 0.5)
                })
            } finally {
                crop.release()
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            if (siftDelegate.isInitialized()) sift.close()
        }
    }

    /**
     * 从已预处理的新帧定位两排随从边框。
     */
    fun detect(frame: ArtworkFrame, frameThreshold: Double): Result {
        return detect(frame, frameThreshold, false)
    }

    /**
     * 保留两排边框分数图的局部峰，供日志槽位约束后选择身份检查范围。
     */
    fun detectCandidates(frame: ArtworkFrame, frameThreshold: Double): Result {
        return detect(frame, frameThreshold, true)
    }

    /**
     * 按样本锚点的投影比例匹配对象，返回原始截图坐标。
     * 不扩展搜索边界；重叠样本命中同一对象时只保留最高分。
     */
    internal fun detectProjected(
        frame: ArtworkFrame, area: PixelRect, locator: GameLayoutLocator,
        projections: List<ObjectFrameRecognition.Projection>, threshold: Double,
    ): List<ObjectFrameRecognition.ProjectedDetection> {
        check(!closed) { "检测器已关闭" }
        frame.checkOpen()
        val image = frame.image
        return DisplayVisualRegionService.reporter.collectPixelRegions(image.cols(), image.rows()) { record ->
            record?.invoke(area)
            val crop = regionImage(image, area)
            try {
                ObjectFrameRecognition.detectProjected(
                    crop,
                    area,
                    locator,
                    projections,
                    frames,
                    threshold,
                    frameMatcher::match
                )
            } finally {
                crop.release()
            }
        }
    }

    fun detectRegion(frame: ArtworkFrame, searchRect: GameRect, threshold: Double): List<Detection> =
        detectRegion(frame, resolveRegion(frame.image, searchRect), threshold)

    fun detectRegion(frame: ArtworkFrame, area: PixelRect, threshold: Double): List<Detection> {
        check(!closed) { "检测器已关闭" }
        frame.checkOpen()
        val image = frame.image
        return DisplayVisualRegionService.reporter.collectPixelRegions(image.cols(), image.rows()) { record ->
            record?.invoke(area)
            if (area.angleDegrees == 0.0) {
                ObjectFrameRecognition.detect(image, area.cvRect(), frames, threshold, frameMatcher::match)
                    .map { Detection(it.rect, it.score) }
            } else {
                val crop = regionImage(image, area)
                try {
                    ObjectFrameRecognition.detect(crop, Rect(0, 0, crop.cols(), crop.rows()), frames, threshold, frameMatcher::match)
                        .map {
                            val rect = it.rect
                            val region = RotatedRegionImage.screenshotRegion(
                                area, rect.x.toDouble(), rect.y.toDouble(), rect.width.toDouble(), rect.height.toDouble(),
                            )
                            Detection(region.cvRect(), it.score, region.angleDegrees)
                        }
                } finally {
                    crop.release()
                }
            }
        }
    }

    private fun detect(frame: ArtworkFrame, frameThreshold: Double, retainLocalPeaks: Boolean): Result {
        check(!closed) { "检测器已关闭" }
        frame.checkOpen()
        return detectRows(frame.image, frameThreshold, retainLocalPeaks)
    }

    private fun detectRows(image: Mat, threshold: Double, retainLocalPeaks: Boolean): Result {
        val start = System.nanoTime()
        val locator = DesktopGameLayout.locator(image.cols(), image.rows(), visualLayout)
            ?: throw IOException("缺少战场布局数据")
        return DisplayVisualRegionService.reporter.collectPixelRegions(image.cols(), image.rows()) { record ->
            fun detectRow(row: BoardRowEnum): List<Detection> {
                val area = rowArea(locator, row)
                record?.invoke(area)
                return detectMinions(image, area.cvRect(), threshold, retainLocalPeaks)
            }
            val enemy = detectRow(BoardRowEnum.OPPOSING)
            val friendly = detectRow(BoardRowEnum.FRIENDLY)
            Result(enemy, friendly, null, (System.nanoTime() - start) / 1_000_000.0, 0.0)
        }
    }

    private fun rowArea(locator: GameLayoutLocator, row: BoardRowEnum): PixelRect {
        val bounds = locator.boardRowBounds(row) ?: throw IOException("无法投影战场行：$row")
        val viewport = locator.viewport.bounds
        // 两行的透视高度不同，保留模板超出投影的范围和 Canny、模糊卷积的边缘像素。
        val margin = 2
        val extra = (frames.maxOf { it.rows() } - bounds.height).coerceAtLeast(0) + margin
        val area = PixelRect(
            maxOf(viewport.left, bounds.left - margin), maxOf(viewport.top, bounds.top - extra),
            minOf(viewport.right, bounds.right + margin), minOf(viewport.bottom, bounds.bottom + extra),
        )
        if (frames.any { area.width < it.cols() || area.height < it.rows() }) {
            throw IOException("战场搜索区域小于边框模板：$row")
        }
        return area
    }

    companion object {
        /**
         * 为多个对象的定位与身份检查准备一份灰度画面。
         */
        fun prepareArtworkFrame(image: FramePixels): ArtworkFrame =
            ArtworkFramePreparer().use { it.prepare(image) }

        internal fun prepareObjectFrame(image: FramePixels): ArtworkFrame =
            ArtworkFramePreparer(normalizeHeight = false).use { it.prepare(image) }

        internal fun prepareObjectFrame(image: BufferedImage): ArtworkFrame =
            ArtworkFramePreparer(normalizeHeight = false).use { it.prepare(image) }

        fun prepareArtworkFrame(image: BufferedImage): ArtworkFrame {
            return ArtworkFramePreparer().use { it.prepare(image) }
        }

        /**
         * 对指定位置的头像与原画做 SIFT 匹配，并通过 RANSAC 检查几何一致性。
         */
        private fun matchCard(
            image: Mat,
            rect: GameRect,
            sift: SiftMatcher,
            artPoints: MatOfKeyPoint,
            artDescriptors: Mat,
        ): CardMatch = matchCard(image, resolveRegion(image, rect), sift, artPoints, artDescriptors)

        private fun matchCard(
            image: Mat, area: PixelRect, sift: SiftMatcher,
            artPoints: MatOfKeyPoint, artDescriptors: Mat,
        ): CardMatch {
            if (area.angleDegrees != 0.0) {
                val crop = regionImage(image, area)
                try {
                    val match = sift.matchPortrait(crop, Rect(0, 0, crop.cols(), crop.rows()), artPoints, artDescriptors)
                        .getOrThrow()
                    val center = match.inlierCenter?.let {
                        val (x, y) = RotatedRegionImage.screenshotPoint(area, it.x, it.y)
                        InlierCenter(x, y)
                    }
                    return CardMatch(match.matched, match.matches, match.inliers, center)
                } finally {
                    crop.release()
                }
            }
            val match = sift.matchPortrait(image, area.cvRect(), artPoints, artDescriptors).getOrThrow()
            val center = match.inlierCenter?.let { InlierCenter(it.x, it.y) }
            return CardMatch(match.matched, match.matches, match.inliers, center)
        }

        private const val FRAME_THRESHOLD = 0.60

        init {
            OpenCV.loadLocally()
        }

        /**
         * 检测单张截图。提供 cachePath 时只读取缓存；否则使用 frameImage、frameRects 和可选原画。
         * 缓存缺失、损坏或版本不匹配时抛出 IOException，不重建缓存。
         * 批量检测时使用 fromImages 或 loadCache 创建实例并通过 use 释放。
         */
        fun detect(
            imagePath: Path,
            cachePath: Path? = null,
            frameImage: Path? = null,
            frameRects: List<GameRect> = emptyList(),
            artPath: Path? = null,
            targetRect: GameRect? = null,
            useOpenCl: Boolean = false,
        ): Result {
            val detector = if (cachePath != null) {
                loadCache(cachePath, useOpenCl)
            } else {
                fromImages(
                    frameImage ?: throw IOException("未提供边框参考截图"),
                    frameRects, artPath, useOpenCl
                )
            }
            return detector.use { it.detect(imagePath, targetRect) }
        }

        /**
         * 从参考截图的指定区域生成边框模板，并提取可选原画的 SIFT 特征。
         */
        fun fromImages(
            frameImage: Path,
            frameRects: List<GameRect>,
            artPath: Path? = null,
            useOpenCl: Boolean = false,
            maskRegions: List<List<MaskRegion>>? = null,
        ): BattlefieldDetector = fromImages(frameRects.map { frameImage to it }, artPath, useOpenCl, maskRegions)

        /**
         * 从各样本对应的截图区域生成边框模板，保留样本和结构掩码的顺序。
         */
        fun fromImages(
            frameSources: List<Pair<Path, GameRect>>,
            artPath: Path? = null,
            useOpenCl: Boolean = false,
            maskRegions: List<List<MaskRegion>>? = null,
            visualLayout: VisualLayoutEnum = VisualLayoutEnum.LARGE_SCREEN,
        ): BattlefieldDetector =
            fromImages(frameSources, artPath, useOpenCl, maskRegions, visualLayout, ::readNormalized)

        internal fun fromImages(
            frameSources: List<Pair<Path, GameRect>>,
            artPath: Path? = null,
            useOpenCl: Boolean = false,
            maskRegions: List<List<MaskRegion>>? = null,
            visualLayout: VisualLayoutEnum = VisualLayoutEnum.LARGE_SCREEN,
            readReference: (Path) -> Mat,
        ): BattlefieldDetector {
            if (frameSources.isEmpty()) throw IOException("未提供边框样本区域")
            val frames = mutableListOf<Mat>()
            val points = MatOfKeyPoint()
            val descriptors = Mat()
            try {
                val references = mutableMapOf<Path, Mat>()
                try {
                    for ((source, rect) in frameSources) {
                        val reference = references.getOrPut(source) { readReference(source) }
                        val crop = regionImage(reference, resolveRegion(reference, rect))
                        try {
                            frames += ObjectFrameRecognition.edgeImage(crop)
                        } finally {
                            crop.release()
                        }
                    }
                } finally {
                    references.values.forEach(Mat::release)
                }
                if (artPath != null) CardArtworkFeatures.extract(artPath, points, descriptors)
                return BattlefieldDetector(frames, points, descriptors, useOpenCl, maskRegions, visualLayout)
            } catch (e: Throwable) {
                frames.forEach(Mat::release)
                points.release()
                descriptors.release()
                throw e
            }
        }

        /**
         * 加载本地模板缓存，不需要原始截图或卡牌原画。
         */
        fun loadCache(
            path: Path,
            useOpenCl: Boolean = false,
            maskRegions: List<List<MaskRegion>>? = null,
            visualLayout: VisualLayoutEnum = VisualLayoutEnum.LARGE_SCREEN,
        ): BattlefieldDetector {
            val frames = mutableListOf<Mat>()
            val points = MatOfKeyPoint()
            val descriptors = Mat()
            try {
                readObjectFrames(Files.readAllBytes(path), path.toString(), frames, points, descriptors)
                return BattlefieldDetector(frames, points, descriptors, useOpenCl, maskRegions, visualLayout)
            } catch (e: Throwable) {
                frames.forEach(Mat::release)
                points.release()
                descriptors.release()
                throw e
            }
        }

        /**
         * 按截图尺寸将 GameRect 转换为 OpenCV 像素区域。
         */
        internal fun resolveRect(image: Mat, rect: GameRect): Rect =
            resolveRegion(image, rect).enclosingPixels().cvRect()

        private fun resolveRegion(image: Mat, rect: GameRect): PixelRect {
            val pixels = CoordinateTransform.viewport(image.cols(), image.rows()).pixelRect(rect.relativeRect())
            if (!PixelRect(0, 0, image.cols(), image.rows()).contains(pixels)) {
                throw IOException("检测区域超出截图或没有有效像素：$pixels")
            }
            return pixels
        }

        private fun PixelRect.cvRect() = Rect(left, top, width, height)

        private fun regionImage(image: Mat, region: PixelRect): Mat =
            RotatedRegionImage.crop(PixelRect(0, 0, image.cols(), image.rows()), region, image::submat)

        /**
         * 读取完整截图，按高度等比例归一化。
         */
        internal fun readNormalized(path: Path): Mat {
            val source = readGray(path)
            try {
                return normalize(source)
            } finally {
                source.release()
            }
        }

        private fun normalize(source: Mat): Mat {
            val normalized = Mat()
            try {
                val scale = OBJECT_FRAME_HEIGHT.toDouble() / source.rows()
                Imgproc.resize(
                    source, normalized, Size(
                        (source.cols() * scale).roundToInt().toDouble(),
                        OBJECT_FRAME_HEIGHT.toDouble()
                    ), 0.0, 0.0, Imgproc.INTER_LINEAR
                )
                return normalized
            } catch (e: Exception) {
                normalized.release()
                throw e
            }
        }

        /**
         * 通过文件字节解码，支持中文路径。
         */
        internal fun readGray(path: Path): Mat = readGray(Files.readAllBytes(path), path.toString())

        /**
         * 将内存中的图片字节解码为灰度图。
         */
        internal fun readGray(data: ByteArray, source: String = "内存图片"): Mat {
            val bytes = MatOfByte(*data)
            try {
                val image = try {
                    Imgcodecs.imdecode(bytes, Imgcodecs.IMREAD_COLOR)
                } catch (failure: CvException) {
                    throw IOException("无法解码图片：$source", failure)
                }
                val gray = Mat()
                try {
                    if (image.empty()) throw IOException("无法解码图片：$source")
                    Imgproc.cvtColor(image, gray, Imgproc.COLOR_BGR2GRAY)
                    return gray
                } catch (failure: Throwable) {
                    gray.release()
                    throw failure
                } finally {
                    image.release()
                }
            } finally {
                bytes.release()
            }
        }
    }

    /**
     * 缓存边框掩码，使用指定的 CPU 或 OpenCL 后端匹配。
     */
    internal class FrameMatcher(private val frames: List<Mat>, useOpenCl: Boolean,
                                maskRegions: List<List<MaskRegion>>? = null) : AutoCloseable {
        private val masks = frames.mapIndexed { index, frame ->
            val regions = maskRegions?.get(index)?.map {
                ObjectFrameRecognition.MaskRegion(it.left, it.right, it.top, it.bottom, it.angleDegrees)
            }
            ObjectFrameRecognition.mask(frame, regions)
        }
        private val gpu: OpenClTemplateMatcher? = try {
            if (useOpenCl) OpenClTemplateMatcher(frames.zip(masks)) else null
        } catch (e: Throwable) {
            masks.forEach(Mat::release)
            throw e
        }

        val deviceName: String? get() = gpu?.deviceName
        val gpuMatches: Long get() = gpu?.completedMatches ?: 0L

        fun match(edges: Mat, index: Int): Mat =
            ObjectFrameRecognition.templateScores(edges, frames[index], masks[index])

        /**
         * 返回各模板的分数矩阵，调用方负责释放。
         */
        fun match(edges: Mat): List<Mat> {
            gpu?.let { return it.match(edges) }
            val results = mutableListOf<Mat>()
            try {
                frames.forEachIndexed { index, frame ->
                    val scores = Mat()
                    results += scores
                    Imgproc.matchTemplate(edges, frame, scores, Imgproc.TM_CCORR_NORMED, masks[index])
                }
                return results
            } catch (e: CvException) {
                results.forEach(Mat::release)
                throw e
            }
        }

        override fun close() {
            gpu?.close()
            masks.forEach(Mat::release)
        }
    }

    /**
     * 在一排随从区域匹配边框，抑制同一随从产生的重复候选。
     */
    private fun detectMinions(
        image: Mat, area: Rect, threshold: Double, retainLocalPeaks: Boolean,
    ): List<Detection> {
        val crop = image.submat(area)
        val edges = try {
            ObjectFrameRecognition.edgeImage(crop)
        } finally {
            crop.release()
        }
        val candidates = mutableListOf<Detection>()
        try {
            val results = frameMatcher.match(edges)
            try {
                for ((index, frame) in frames.withIndex()) {
                    val scores = results[index]
                    val values = FloatArray((scores.total()).toInt())
                    scores.get(0, 0, values)
                    for (i in values.indices) {
                        if (!values[i].isFinite()) values[i] = -1f
                    }
                    if (retainLocalPeaks) {
                        val width = scores.cols()
                        val height = scores.rows()
                        for (y in 0 until height) for (x in 0 until width) {
                            val value = values[y * width + x]
                            if (value < threshold) continue
                            var peak = true
                            for (dy in -1..1) for (dx in -1..1) {
                                val nx = x + dx
                                val ny = y + dy
                                if (nx in 0 until width && ny in 0 until height && values[ny * width + nx] > value) peak =
                                    false
                            }
                            if (peak) candidates += Detection(
                                Rect(area.x + x, area.y + y, frame.cols(), frame.rows()),
                                value.toDouble()
                            )
                        }
                        continue
                    }
                    scores.put(0, 0, values)
                    while (true) {
                        val peak = Core.minMaxLoc(scores)
                        if (peak.maxVal < threshold) break
                        val x = peak.maxLoc.x.toInt()
                        val y = peak.maxLoc.y.toInt()
                        candidates += Detection(Rect(area.x + x, area.y + y, frame.cols(), frame.rows()), peak.maxVal)
                        Imgproc.rectangle(
                            scores,
                            Point(maxOf(0, x - frame.cols() / 2).toDouble(), 0.0),
                            Point(minOf(scores.cols() - 1, x + frame.cols() / 2).toDouble(), scores.rows() - 1.0),
                            Scalar(-1.0), -1
                        )
                    }
                }
            } finally {
                results.forEach(Mat::release)
            }
        } finally {
            edges.release()
        }
        if (retainLocalPeaks) return candidates
        val selected = mutableListOf<Detection>()
        for (candidate in candidates.sortedByDescending { it.score }) {
            if (selected.none { abs(it.rect.x - candidate.rect.x) < candidate.rect.width * 0.65 }) {
                selected += candidate
            }
        }
        return selected.sortedBy { it.rect.x }
    }

}

