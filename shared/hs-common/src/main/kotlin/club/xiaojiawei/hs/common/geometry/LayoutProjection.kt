package club.xiaojiawei.hs.common.geometry

import java.util.Random
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 将场景几何投影到实际游戏视口，并区分截图和输入原点。
 * @author 肖嘉威
 * @date 2026/12/9 22:48
 */
data class LayoutViewport(
    val bounds: PixelRect,
    val screenshotOrigin: PixelPoint = PixelPoint(0, 0),
    val inputOrigin: PixelPoint = PixelPoint(0, 0),
) {
    init {
        require(bounds.width > 0 && bounds.height > 0 && bounds.angleDegrees == 0.0)
    }

    fun screenshot(point: LayoutPixel) = LayoutPixel(point.x - screenshotOrigin.x, point.y - screenshotOrigin.y)
    fun screenshot(rect: PixelRect) = rect.translated(-screenshotOrigin.x, -screenshotOrigin.y)
    fun input(point: PixelPoint) = PixelPoint(point.x - inputOrigin.x, point.y - inputOrigin.y)
    fun input(target: ProjectedInput): ProjectedInput {
        if (inputOrigin.x == 0 && inputOrigin.y == 0) return target
        return target.translated(-inputOrigin.x, -inputOrigin.y)
    }
}

/**
 * 命中点用于实际输入，碰撞框用于绘制。避开遮挡时命中点可能偏离框中心。
 */
data class ProjectedInput(val point: PixelPoint, val bounds: PixelRect? = null) {
    // 手势复核只比较定位结果，不比较每次投影生成的命中检测函数。
    private var hitTest: ((PixelPoint) -> Boolean)? = null

    private var hits = emptyList<LayoutPolygon>()
    private var face: LayoutPolygon? = null
    private var blockers = emptyList<LayoutPolygon>()
    private val sampler by lazy {
        bounds?.takeIf { it.width > 0 && it.height > 0 }?.let { InputTargetSampler(it, hits, face, blockers) }
    }

    val safeAreas: List<LayoutPolygon> get() = sampler?.areas.orEmpty()

    internal constructor(
        point: PixelPoint, bounds: PixelRect?, hits: List<LayoutPolygon>, face: LayoutPolygon?,
        blockers: List<LayoutPolygon>, hitTest: (PixelPoint) -> Boolean,
    ) : this(point, bounds) {
        this.hits = hits
        this.face = face
        this.blockers = blockers
        this.hitTest = hitTest
    }

    internal fun translated(dx: Int, dy: Int): ProjectedInput {
        fun translate(area: LayoutPolygon) = LayoutPolygon(area.points.map { LayoutPixel(it.x + dx, it.y + dy) })
        return ProjectedInput(
            PixelPoint(point.x + dx, point.y + dy), bounds?.translated(dx, dy),
            hits.map(::translate), face?.let(::translate), blockers.map(::translate),
        ) { accepts(PixelPoint(it.x - dx, it.y - dy)) }
    }

    fun accepts(candidate: PixelPoint): Boolean = candidate == point ||
            bounds?.rotatedRect()
                ?.containsPixel(candidate.x, candidate.y) == true && hitTest?.invoke(candidate) != false

    fun sampleClick(width: Int, height: Int): ProjectedInput =
        sample(width, height, false, ThreadLocalRandom.current())

    fun sampleDrag(width: Int, height: Int): ProjectedInput =
        sample(width, height, true, ThreadLocalRandom.current())

    internal fun sample(width: Int, height: Int, drag: Boolean, random: Random): ProjectedInput {
        val source = sampler ?: return this
        if (source.areas.isEmpty()) return this
        repeat(12) {
            val candidate = source.sample(random, drag) ?: return@repeat
            if (candidate.x in 0 until width && candidate.y in 0 until height && accepts(candidate)) {
                return ProjectedInput(candidate, bounds, hits, face, blockers, ::accepts)
            }
        }
        return this
    }
}

data class LayoutPixel(val x: Double, val y: Double) {
    internal fun turn(b: LayoutPixel, c: LayoutPixel): Double =
        (b.x - x) * (c.y - y) - (b.y - y) * (c.x - x)
}

data class LayoutPolygon(val points: List<LayoutPixel>) {
    internal fun contains(point: LayoutPixel): Boolean =
        point.x >= bounds.left && point.x <= bounds.right && point.y >= bounds.top && point.y <= bounds.bottom &&
                points.indices.all { i -> points[i].turn(points[(i + 1) % points.size], point) >= 0.0 }

    internal fun intersects(other: LayoutPolygon): Boolean {
        if (bounds.right < other.bounds.left || other.bounds.right < bounds.left ||
            bounds.bottom < other.bounds.top || other.bounds.bottom < bounds.top
        ) return false
        fun separated(edges: List<LayoutPixel>, vertices: List<LayoutPixel>) = edges.indices.any { index ->
            val start = edges[index]
            val end = edges[(index + 1) % edges.size]
            start != end && vertices.all { start.turn(end, it) < 0.0 }
        }
        return !separated(points, other.points) && !separated(other.points, points)
    }

    val bounds = PixelRect(
        floor(points.minOf { it.x }).toInt(),
        floor(points.minOf { it.y }).toInt(),
        ceil(points.maxOf { it.x }).toInt(),
        ceil(points.maxOf { it.y }).toInt(),
    )
}

internal data class LayoutCamera(
    val viewX: Double,
    val viewY: Double,
    val viewWidth: Double,
    val viewHeight: Double,
    val near: Double,
    val far: Double,
    val halfHeight: Double,
    val orthographic: Boolean,
    val shiftX: Double,
    val shiftY: Double,
)

internal class LayoutProjection(pose: LayoutPose, camera: LayoutCamera, viewport: LayoutViewport) {
    private val world = pose.copy(scale = LayoutVector.ONE).transform()
    private val local = checkNotNull(world.inverse())
    private val frame = viewport.bounds
    private val left = frame.left + camera.viewX * frame.width
    private val top = frame.top + (1 - camera.viewY - camera.viewHeight) * frame.height
    private val width = camera.viewWidth * frame.width
    private val height = camera.viewHeight * frame.height
    private val centerX = left + width * (0.5 - camera.shiftX)
    private val centerY = top + height * (0.5 + camera.shiftY)
    private val units = height / (2 * camera.halfHeight)
    private val near = camera.near
    private val far = camera.far
    private val orthographic = camera.orthographic
    private val clipLeft = maxOf(left, frame.left.toDouble())
    private val clipTop = maxOf(top, frame.top.toDouble())
    private val clipRight = minOf(left + width, frame.right.toDouble())
    private val clipBottom = minOf(top + height, frame.bottom.toDouble())

    init {
        require(width > 0 && height > 0 && units.isFinite() && units > 0 && near < far)
        require(orthographic || near > 0)
    }

    fun point(point: LayoutVector): LayoutPixel? =
        pointUnclipped(point)?.takeIf { it.x in clipLeft..clipRight && it.y in clipTop..clipBottom }

    internal fun pointUnclipped(point: LayoutVector): LayoutPixel? {
        val p = local.point(point)
        if (p.z !in near..far) return null
        return pixel(p)
    }

    fun imagePlane(mount: LayoutTransform): CoordinateTransform? {
        val origin = local.point(mount.position)
        if (origin.z !in near..far) return null
        val center = pixel(origin)
        val scale = if (orthographic) units else units / origin.z
        val width = sqrt(mount.xAxis.dot(mount.xAxis)) * scale
        val height = sqrt(mount.zAxis.dot(mount.zAxis)) * scale
        if (width <= 0 || height <= 0) return null
        return CoordinateTransform(center.x, center.y, width, height)
    }

    fun project(points: List<LayoutVector>, edges: List<Pair<Int, Int>> = emptyList()): LayoutPolygon? {
        val view = points.map(local::point)
        val pixels = view.filter { it.z in near..far }.mapTo(mutableListOf(), ::pixel)
        for ((start, end) in edges) {
            val a = view[start]
            val b = view[end]
            for (plane in listOf(near, far)) {
                if ((a.z < plane && b.z > plane) || (a.z > plane && b.z < plane)) {
                    pixels += pixel(a + (b - a) * ((plane - a.z) / (b.z - a.z)))
                }
            }
        }
        return clipToViewport(hull(pixels))
    }

    fun projectTriangles(points: List<LayoutVector>, indices: IntArray): List<LayoutPolygon> {
        val pixels = points.map(::pointUnclipped)
        return buildList {
            for (i in indices.indices step 3) {
                val a = pixels[indices[i]] ?: continue
                val b = pixels[indices[i + 1]] ?: continue
                val c = pixels[indices[i + 2]] ?: continue
                if (maxOf(a.x, b.x, c.x) <= clipLeft || minOf(a.x, b.x, c.x) >= clipRight ||
                    maxOf(a.y, b.y, c.y) <= clipTop || minOf(a.y, b.y, c.y) >= clipBottom
                ) continue
                val turn = a.turn(b, c)
                if (turn == 0.0) continue
                val triangle = if (turn > 0) listOf(a, b, c) else listOf(a, c, b)
                clipToViewport(triangle)?.let(::add)
            }
        }
    }

    private fun clipToViewport(hull: List<LayoutPixel>): LayoutPolygon? {
        if (hull.size < 3) return null
        if (hull.all { it.x in clipLeft..clipRight && it.y in clipTop..clipBottom }) return LayoutPolygon(hull)
        val horizontally = clip(clip(hull, true, clipLeft, true), true, clipRight, false)
        val clipped = clip(clip(horizontally, false, clipTop, true), false, clipBottom, false)
        return clipped.takeIf { it.size >= 3 }?.let(::LayoutPolygon)
    }

    fun ray(point: PixelPoint): LayoutRay {
        val x = (point.x + 0.5 - centerX) / units
        val y = (centerY - point.y - 0.5) / units
        val direction = if (orthographic) LayoutVector(0.0, 0.0, 1.0) else LayoutVector(x, y, 1.0)
        val origin = if (orthographic) LayoutVector(x, y, near) else direction * near
        return LayoutRay(world.point(origin), world.direction(direction), far - near)
    }

    fun horizontalBounds(): ClosedFloatingPointRange<Double> {
        check(orthographic)
        val min = world.point(LayoutVector((left - centerX) / units, 0.0, near)).x
        val max = world.point(LayoutVector((left + width - centerX) / units, 0.0, near)).x
        return min..max
    }

    internal fun screenCanvas(planeDistance: Double, referenceHeight: Double): LayoutTransform {
        val worldPerPixel = (if (orthographic) 1.0 else planeDistance) / units
        val scale = height * worldPerPixel / referenceHeight
        val center = LayoutVector(
            (left + width / 2 - centerX) * worldPerPixel,
            (centerY - top - height / 2) * worldPerPixel,
            planeDistance,
        )
        return world * LayoutPose(center, LayoutRotation.IDENTITY, LayoutVector.ONE * scale).transform()
    }

    private fun pixel(point: LayoutVector): LayoutPixel {
        val scale = if (orthographic) units else units / point.z
        return LayoutPixel(centerX + point.x * scale, centerY - point.y * scale)
    }

    private fun clip(
        points: List<LayoutPixel>,
        horizontal: Boolean,
        boundary: Double,
        above: Boolean
    ): List<LayoutPixel> {
        if (points.isEmpty()) return points
        fun coordinate(point: LayoutPixel) = if (horizontal) point.x else point.y
        fun inside(value: Double) = if (above) value >= boundary else value <= boundary
        val result = mutableListOf<LayoutPixel>()
        var previous = points.last()
        for (point in points) {
            val a = coordinate(previous)
            val b = coordinate(point)
            if (inside(a) != inside(b)) {
                val t = (boundary - a) / (b - a)
                result += if (horizontal) LayoutPixel(boundary, previous.y + (point.y - previous.y) * t)
                else LayoutPixel(previous.x + (point.x - previous.x) * t, boundary)
            }
            if (inside(b)) result += point
            previous = point
        }
        return result
    }

    companion object {
        internal fun hull(points: List<LayoutPixel>): List<LayoutPixel> {
            val sorted = points.distinct().sortedWith(compareBy(LayoutPixel::x, LayoutPixel::y))
            if (sorted.size < 3) return emptyList()
            fun chain(path: List<LayoutPixel>): List<LayoutPixel> {
                val result = mutableListOf<LayoutPixel>()
                for (point in path) {
                    while (result.size > 1 && result[result.lastIndex - 1].turn(result.last(), point) <= 0.0) {
                        result.removeAt(result.lastIndex)
                    }
                    result += point
                }
                return result.dropLast(1)
            }
            return chain(sorted) + chain(sorted.asReversed())
        }

        fun halfHeight(orthographic: Boolean, size: Double, fov: Double): Double =
            if (orthographic) size else tan(Math.toRadians(fov) / 2)
    }
}

internal data class LayoutRay(val origin: LayoutVector, val direction: LayoutVector, val depth: Double)

internal sealed interface LayoutShape {
    fun project(transform: LayoutTransform, projection: LayoutProjection): LayoutPolygon?
    fun intersect(ray: LayoutRay): Double?
}

internal data class LayoutBox(val center: LayoutVector, val size: LayoutVector) : LayoutShape {
    private val lower = center - size * 0.5
    private val upper = center + size * 0.5
    fun wholeWidth(transform: LayoutTransform): Double =
        abs(transform.xAxis.x) * size.x + abs(transform.yAxis.x) * size.y + abs(transform.zAxis.x) * size.z

    fun corners(transform: LayoutTransform): List<LayoutVector> =
        List(8) { i ->
            transform.point(
                LayoutVector(
                    if (i and 1 == 0) lower.x else upper.x,
                    if (i and 2 == 0) lower.y else upper.y,
                    if (i and 4 == 0) lower.z else upper.z,
                )
            )
        }

    override fun project(transform: LayoutTransform, projection: LayoutProjection): LayoutPolygon? =
        projection.project(corners(transform), edges)

    override fun intersect(ray: LayoutRay): Double? {
        var enter = 0.0
        var exit = ray.depth
        fun intersectAxis(origin: Double, direction: Double, low: Double, high: Double): Boolean {
            if (abs(direction) < 1e-12) return origin in low..high
            val a = (low - origin) / direction
            val b = (high - origin) / direction
            enter = maxOf(enter, minOf(a, b))
            exit = minOf(exit, maxOf(a, b))
            return enter <= exit
        }
        return if (intersectAxis(ray.origin.x, ray.direction.x, lower.x, upper.x) &&
            intersectAxis(ray.origin.y, ray.direction.y, lower.y, upper.y) &&
            intersectAxis(ray.origin.z, ray.direction.z, lower.z, upper.z)
        ) enter else null
    }

    companion object {
        private val edges = (0..7).flatMap { start ->
            listOf(1, 2, 4).filter { start and it == 0 }.map { start to (start or it) }
        }
    }
}

internal data class LayoutSphere(val center: LayoutVector, val radius: Double) : LayoutShape {
    override fun project(transform: LayoutTransform, projection: LayoutProjection): LayoutPolygon? =
        projection.project(samples.map { transform.point(center + it * radius) })

    override fun intersect(ray: LayoutRay): Double? {
        val delta = ray.origin - center
        val a = ray.direction.dot(ray.direction)
        val b = delta.dot(ray.direction)
        val c = delta.dot(delta) - radius * radius
        if (c <= 0.0) return 0.0
        val discriminant = b * b - a * c
        if (discriminant < 0) return null
        return ((-b - sqrt(discriminant)) / a).takeIf { it in 0.0..ray.depth }
    }

    companion object {
        private val samples = (0..8).flatMap { row ->
            val latitude = Math.PI * row / 8
            val y = kotlin.math.cos(latitude)
            val ring = kotlin.math.sin(latitude)
            (0 until 32).map { column ->
                val angle = 2 * Math.PI * column / 32
                LayoutVector(ring * kotlin.math.cos(angle), y, ring * kotlin.math.sin(angle))
            }
        }
    }
}
