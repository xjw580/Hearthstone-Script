package club.xiaojiawei.hs.app.bean

import club.xiaojiawei.hs.app.utils.GameCoordinateTransform
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.RelativeRect
import club.xiaojiawei.hs.common.util.RandomUtil
import java.awt.Point
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * @author 肖嘉威 xjw580@qq.com
 * @date 2024/8/28 15:15
 */
open class GameRect @JvmOverloads constructor(
    left: Double,
    right: Double,
    top: Double,
    bottom: Double,
    angleDegrees: Double = 0.0,
) {
    internal constructor(rect: RelativeRect) : this(rect.left, rect.right, rect.top, rect.bottom, rect.angleDegrees)

    private val relative = RelativeRect(left, top, right, bottom, angleDegrees)
    val left: Double get() = relative.left
    val right: Double get() = relative.right
    val top: Double get() = relative.top
    val bottom: Double get() = relative.bottom
    val angleDegrees: Double get() = relative.angleDegrees

    internal fun relativeRect(): RelativeRect = relative

    open fun copy(left: Double = this.left, right: Double = this.right, top: Double = this.top, bottom: Double = this.bottom): GameRect =
        GameRect(left, right, top, bottom, angleDegrees)

    final override fun equals(other: Any?): Boolean = other is GameRect && relative == other.relative

    final override fun hashCode(): Int = relative.hashCode()

    override fun toString() = "GameRect(left=$left, right=$right, top=$top, bottom=$bottom, angleDegrees=$angleDegrees)"

    fun getClickPos(realW: Int, realH: Int): Point {
        if (angleDegrees != 0.0) {
            return rotatedClickPos(CoordinateTransform.viewport(realW, realH), realW, realH)
        }
        val (x, y, width, height) = getRelativeRect(realW, realH)
        val maxX = if (width == 0.0) x.toInt() else ceil(x + width).toInt() - 1
        val maxY = if (height == 0.0) y.toInt() else ceil(y + height).toInt() - 1
        val pointX: Int = RandomUtil.getRandom(x.toInt(), maxX)
        val pointY: Int = RandomUtil.getRandom(y.toInt(), maxY)
        return Point(pointX, pointY)
    }

    internal fun rotatedClickPos(transform: CoordinateTransform, width: Int, height: Int): Point {
        val region = transform.rotatedRect(relative)
        require(PixelRect(0, 0, width, height).rotatedRect().contains(region)) { "控件区域超出游戏窗口" }
        fun point(x: Double, y: Double): Point? {
            val px = x.roundToInt()
            val py = y.roundToInt()
            return if (px in 0 until width && py in 0 until height &&
                region.contains(px.toDouble(), py.toDouble())
            ) Point(px, py) else null
        }
        repeat(12) {
            val (x, y) = region.point((Random.nextDouble() - 0.5) * region.width, (Random.nextDouble() - 0.5) * region.height)
            point(x, y)?.let { return it }
        }
        return checkNotNull(point(region.centerX, region.centerY)) { "控件没有可点击的像素" }
    }

    fun getRelativeRect(realW: Int, realH: Int): Rect {
        check(isValid()) { "游戏区域未配置" }
        return GameCoordinateTransform.rect(this, realW, realH)
    }


    fun isValid(): Boolean = this != INVALID

    fun isInvalid(): Boolean = this == INVALID

    companion object {
        val INVALID: GameRect = GameRect(0.0, 0.0, 0.0, 0.0)
    }
}

/**
 * 带控件用途注释的游戏区域
 */
class CommentedGameRect @JvmOverloads constructor(
    left: Double, right: Double, top: Double, bottom: Double, val comment: String, angleDegrees: Double = 0.0,
) : GameRect(left, right, top, bottom, angleDegrees) {
    override fun copy(left: Double, right: Double, top: Double, bottom: Double) =
        CommentedGameRect(left, right, top, bottom, comment, angleDegrees)
}

data class Rect(val x: Double, val y: Double, val width: Double, val height: Double)
