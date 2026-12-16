package club.xiaojiawei.hs.common.geometry

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 布局节点使用的三维局部变换。
 * @author 肖嘉威
 * @date 2026/12/9 22:47
 */
data class LayoutPose(val position: LayoutVector, val rotation: LayoutRotation, val scale: LayoutVector) {
    internal fun transform() = LayoutTransform(
        position,
        rotation.apply(LayoutVector(scale.x, 0.0, 0.0)),
        rotation.apply(LayoutVector(0.0, scale.y, 0.0)),
        rotation.apply(LayoutVector(0.0, 0.0, scale.z)),
    )

    companion object {
        val IDENTITY = LayoutPose(LayoutVector.ZERO, LayoutRotation.IDENTITY, LayoutVector.ONE)
    }
}

data class LayoutVector(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: LayoutVector) = LayoutVector(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: LayoutVector) = LayoutVector(x - other.x, y - other.y, z - other.z)
    operator fun times(factor: Double) = LayoutVector(x * factor, y * factor, z * factor)
    fun dot(other: LayoutVector): Double = x * other.x + y * other.y + z * other.z
    fun cross(other: LayoutVector) =
        LayoutVector(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

    companion object {
        val ZERO = LayoutVector(0.0, 0.0, 0.0)
        val ONE = LayoutVector(1.0, 1.0, 1.0)
    }
}

data class LayoutRotation(val x: Double, val y: Double, val z: Double, val w: Double) {
    operator fun times(other: LayoutRotation) = LayoutRotation(
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w,
        w * other.w - x * other.x - y * other.y - z * other.z,
    )

    internal fun apply(vector: LayoutVector): LayoutVector {
        val axis = LayoutVector(x, y, z)
        val lengthSquared = axis.dot(axis) + w * w
        require(lengthSquared > 0.0 && lengthSquared.isFinite()) { "布局旋转无效" }
        val cross = axis.cross(vector)
        return vector + (cross * w + axis.cross(cross)) * (2.0 / lengthSquared)
    }

    companion object {
        val IDENTITY = LayoutRotation(0.0, 0.0, 0.0, 1.0)

        internal fun eulerDegrees(angles: LayoutVector): LayoutRotation {
            val x = Math.toRadians(angles.x) / 2
            val y = Math.toRadians(angles.y) / 2
            val z = Math.toRadians(angles.z) / 2
            return LayoutRotation(0.0, sin(y), 0.0, cos(y)) *
                    LayoutRotation(sin(x), 0.0, 0.0, cos(x)) *
                    LayoutRotation(0.0, 0.0, sin(z), cos(z))
        }

        fun yawAndRoll(yawDegrees: Double, rollDegrees: Double): LayoutRotation {
            val yaw = Math.toRadians(yawDegrees) / 2
            val roll = Math.toRadians(rollDegrees) / 2
            return LayoutRotation(0.0, sin(yaw), 0.0, cos(yaw)) *
                    LayoutRotation(0.0, 0.0, sin(roll), cos(roll))
        }
    }
}

internal data class LayoutTransform(
    val position: LayoutVector,
    val xAxis: LayoutVector,
    val yAxis: LayoutVector,
    val zAxis: LayoutVector,
) {
    fun point(v: LayoutVector) = position + direction(v)
    fun direction(v: LayoutVector) = xAxis * v.x + yAxis * v.y + zAxis * v.z

    operator fun times(child: LayoutTransform) = LayoutTransform(
        point(child.position), direction(child.xAxis), direction(child.yAxis), direction(child.zAxis),
    )

    fun inverse(): LayoutTransform? {
        val determinant = xAxis.dot(yAxis.cross(zAxis))
        if (!determinant.isFinite() || abs(determinant) < 1e-12) return null
        val x = yAxis.cross(zAxis) * (1 / determinant)
        val y = zAxis.cross(xAxis) * (1 / determinant)
        val z = xAxis.cross(yAxis) * (1 / determinant)
        return LayoutTransform(
            LayoutVector(-x.dot(position), -y.dot(position), -z.dot(position)),
            LayoutVector(x.x, y.x, z.x),
            LayoutVector(x.y, y.y, z.y),
            LayoutVector(x.z, y.z, z.z),
        )
    }
}
