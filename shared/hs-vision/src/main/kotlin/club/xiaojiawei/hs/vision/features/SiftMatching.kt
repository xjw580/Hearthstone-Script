package club.xiaojiawei.hs.vision.features

import club.xiaojiawei.hs.common.geometry.HandVisibility
import club.xiaojiawei.hs.common.geometry.LayoutPolygon
import club.xiaojiawei.hs.common.geometry.PixelRect
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgproc.Imgproc

/**
 * 使用 SIFT、近邻距离比与 RANSAC 匹配像素特征。
 * @author 肖嘉威
 * @date 2026/11/26 15:43
 */
class SiftMatching(
    private val spec: SiftMatchSpec = SiftMatchSpec(),
    private val extraction: SiftExtractionSpec = SiftExtractionSpec(),
) : AutoCloseable {
    private var sift: SIFT? = SIFT.create(extraction.maxFeatures, extraction.octaveLayers, extraction.contrastThreshold)
    private var matcher: BFMatcher? = BFMatcher.create(Core.NORM_L2, false)
    private val emptyMask = Mat()
    private val points = MatOfKeyPoint()
    private val descriptors = Mat()
    private val sourcePoints = MatOfPoint2f()
    private val targetPoints = MatOfPoint2f()
    private val inlierMask = Mat()
    private val resizedGray = Mat()
    private val resizedMask = Mat()
    private var closed = false

    data class InlierCenter(val x: Double, val y: Double)

    data class Match(val matched: Boolean, val matches: Int, val inliers: Int, val inlierCenter: InlierCenter? = null)

    class ArtworkRegion(
        val mesh: LayoutPolygon, val selection: PixelRect?, val handVisibility: HandVisibility?,
    ) {
        val bounds = mesh.bounds
    }

    /**
     * 按原画网格提取特征。局部选区约束有效内点，保留周围纹理供特征描述使用。
     */
    fun matchArtwork(
        gray: Mat, region: ArtworkRegion, referencePoints: MatOfKeyPoint, referenceDescriptors: Mat,
    ): Match {
        val bounds = region.bounds
        val scale = 260.0 / maxOf(gray.cols(), gray.rows())
        val image = Mat()
        val mask = Mat()
        val outline = MatOfPoint()
        try {
            Imgproc.resize(gray, image, Size(), scale, scale, Imgproc.INTER_CUBIC)
            val sx = image.cols().toDouble() / bounds.width
            val sy = image.rows().toDouble() / bounds.height
            outline.fromList(region.mesh.points.map {
                Point((it.x - bounds.left) * sx, (it.y - bounds.top) * sy)
            })
            mask.create(image.rows(), image.cols(), CvType.CV_8UC1)
            mask.setTo(Scalar(0.0))
            Imgproc.fillConvexPoly(mask, outline, Scalar(255.0))
            val visible = region.handVisibility
            for (cover in visible?.occluders.orEmpty()) {
                outline.fromList(cover.points.map { Point((it.x - bounds.left) * sx, (it.y - bounds.top) * sy) })
                Imgproc.fillConvexPoly(mask, outline, Scalar(0.0))
            }
            extractInto(image, mask, points, descriptors)
            val selection = region.selection?.rotatedRect()
            val match = matchFeatures(points, descriptors, referencePoints, referenceDescriptors) { x, y ->
                val px = bounds.left + (x + 0.5) / sx
                val py = bounds.top + (y + 0.5) / sy
                (selection == null || selection.contains(px, py)) && (visible == null || visible.contains(px, py))
            }
            val center = match.inlierCenter?.let {
                InlierCenter(bounds.left + (it.x + 0.5) / sx - 0.5, bounds.top + (it.y + 0.5) / sy - 0.5)
            }
            val owned = visible == null || center != null && visible.contains(center.x + 0.5, center.y + 0.5)
            return match.copy(matched = match.matched && owned, inlierCenter = center)
        } finally {
            outline.release()
            mask.release()
            image.release()
        }
    }

    fun match(
        observedGray: Mat,
        referencePoints: MatOfKeyPoint,
        referenceDescriptors: Mat,
        mask: Mat? = null,
    ): Match {
        extractInto(observedGray, mask, points, descriptors)
        return matchFeatures(points, descriptors, referencePoints, referenceDescriptors)
    }

    /**
     * 将对象原画区域归一化为椭圆蒙版，返回映射回输入灰度矩阵的内点中心。
     */
    fun matchPortrait(gray: Mat, area: Rect, referencePoints: MatOfKeyPoint, referenceDescriptors: Mat): Match {
        val crop = gray.submat(area)
        val portrait = Mat()
        val mask = Mat.zeros(260, 220, CvType.CV_8UC1)
        try {
            Imgproc.resize(crop, portrait, Size(220.0, 260.0), 0.0, 0.0, Imgproc.INTER_CUBIC)
            Imgproc.ellipse(mask, Point(110.0, 125.0), Size(94.0, 114.0), 0.0, 0.0, 360.0, Scalar(255.0), -1)
            val match = match(portrait, referencePoints, referenceDescriptors, mask)
            val mapped = match.inlierCenter?.let {
                InlierCenter(
                    area.x + (it.x + 0.5) * area.width / portrait.cols() - 0.5,
                    area.y + (it.y + 0.5) * area.height / portrait.rows() - 0.5,
                )
            }
            return match.copy(inlierCenter = mapped)
        } finally {
            crop.release()
            portrait.release()
            mask.release()
        }
    }

    fun extractInto(gray: Mat, mask: Mat?, outputPoints: MatOfKeyPoint, outputDescriptors: Mat) {
        check(!closed) { "特征匹配器已关闭" }
        val dimension = extraction.maxDimension
        if (dimension == null) {
            sift!!.detectAndCompute(gray, mask ?: emptyMask, outputPoints, outputDescriptors)
            return
        }
        val scale = dimension.toDouble() / maxOf(gray.cols(), gray.rows())
        Imgproc.resize(gray, resizedGray, Size(), scale, scale, Imgproc.INTER_AREA)
        val inputMask = if (mask == null) emptyMask else {
            Imgproc.resize(mask, resizedMask, resizedGray.size(), 0.0, 0.0, Imgproc.INTER_NEAREST)
            resizedMask
        }
        sift!!.detectAndCompute(resizedGray, inputMask, outputPoints, outputDescriptors)
        val scaleX = gray.cols().toDouble() / resizedGray.cols()
        val scaleY = gray.rows().toDouble() / resizedGray.rows()
        val keypoints = outputPoints.toArray()
        keypoints.forEach {
            it.pt.x = (it.pt.x + 0.5) * scaleX - 0.5
            it.pt.y = (it.pt.y + 0.5) * scaleY - 0.5
            it.size *= (1.0 / scale).toFloat()
        }
        outputPoints.fromArray(*keypoints)
    }

    fun matchFeatures(
        observedPoints: MatOfKeyPoint,
        observedDescriptors: Mat,
        referencePoints: MatOfKeyPoint,
        referenceDescriptors: Mat,
        acceptsInlier: ((Double, Double) -> Boolean)? = null,
    ): Match {
        check(!closed) { "特征匹配器已关闭" }
        val pairs = mutableListOf<MatOfDMatch>()
        try {
            if (observedDescriptors.empty() || referenceDescriptors.rows() < 2) return Match(false, 0, 0)
            matcher!!.knnMatch(observedDescriptors, referenceDescriptors, pairs, 2)
            val good = pairs.mapNotNull {
                val pair = it.toArray()
                pair.firstOrNull()?.takeIf { pair.size == 2 && it.distance < spec.featureRatio * pair[1].distance }
            }.sortedBy { it.distance }.distinctBy { it.trainIdx }
            if (good.size < spec.minInliers) return Match(false, good.size, 0)
            val original = referencePoints.toArray()
            val observed = observedPoints.toArray()
            sourcePoints.fromList(good.map { original[it.trainIdx].pt })
            targetPoints.fromList(good.map { observed[it.queryIdx].pt })
            val transform = Calib3d.findHomography(
                sourcePoints,
                targetPoints,
                Calib3d.RANSAC,
                spec.reprojectionThreshold,
                inlierMask
            )
            try {
                if (transform.empty()) return Match(false, good.size, 0)
                val flags = ByteArray(good.size)
                inlierMask.get(0, 0, flags)
                val inliers = good.indices.filter { flags[it].toInt() != 0 }
                val locations = inliers.map { observed[good[it].queryIdx].pt }
                val center = if (locations.isEmpty()) null else {
                    val xs = locations.map { it.x }.sorted()
                    val ys = locations.map { it.y }.sorted()
                    val lower = (locations.size - 1) / 2
                    val upper = locations.size / 2
                    val medianX = (xs[lower] + xs[upper]) / 2
                    val medianY = (ys[lower] + ys[upper]) / 2
                    InlierCenter(medianX, medianY)
                }
                // 按参考特征范围校验内点覆盖比例。
                val originalLocations = inliers.map { original[good[it].trainIdx].pt }
                val spread = originalLocations.isNotEmpty() &&
                        originalLocations.maxOf { it.x } - originalLocations.minOf { it.x } >=
                        (original.maxOf { it.pt.x } - original.minOf { it.pt.x }) * spec.minSpreadRatio &&
                        originalLocations.maxOf { it.y } - originalLocations.minOf { it.y } >=
                        (original.maxOf { it.pt.y } - original.minOf { it.pt.y }) * spec.minSpreadRatio
                return Match(
                    inliers.size >= spec.minInliers &&
                            inliers.size.toDouble() / good.size >= spec.minInlierRatio && spread &&
                            (acceptsInlier == null || locations.any { acceptsInlier(it.x, it.y) }),
                    good.size,
                    inliers.size,
                    center,
                )
            } finally {
                transform.release()
            }
        } finally {
            pairs.forEach(Mat::release)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        sift = null
        matcher = null
        emptyMask.release()
        points.release()
        descriptors.release()
        sourcePoints.release()
        targetPoints.release()
        inlierMask.release()
        resizedGray.release()
        resizedMask.release()
    }
}
