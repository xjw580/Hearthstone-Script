package club.xiaojiawei.hs.common.geometry

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 采色带在原始投影长轴及其顺时针法线上的相对修正。
 * @author 肖嘉威
 * @date 2026/12/13 12:18
 */
data class BandAdjustment(
    val offsetLength: Double = 0.0,
    val offsetThickness: Double = 0.0,
    val lengthScale: Double = 1.0,
    val thicknessScale: Double = 1.0,
    val angleDegrees: Double = 0.0,
) {
    val valid: Boolean
        get() = offsetLength.isFinite() && offsetThickness.isFinite() && angleDegrees.isFinite() &&
                lengthScale.isFinite() && lengthScale > 0 && thicknessScale.isFinite() && thicknessScale > 0

    fun applyTo(base: PixelRect): RotatedRect? {
        if (!valid || !base.usable()) return null
        val axes = base.rotatedRect()
        val horizontal = base.width >= base.height
        val (x, y) = axes.point(
            axes.width * if (horizontal) offsetLength else -offsetThickness,
            axes.height * if (horizontal) offsetThickness else offsetLength,
        )
        return RotatedRect(
            x, y, axes.width * if (horizontal) lengthScale else thicknessScale,
            axes.height * if (horizontal) thicknessScale else lengthScale, axes.angleDegrees + angleDegrees,
        ).takeIf { it.usable() }
    }

    companion object {
        fun from(base: PixelRect, edited: RotatedRect): BandAdjustment? {
            if (!base.usable() || !edited.usable()) return null
            val axes = base.rotatedRect()
            val x = axes.localX(edited.centerX, edited.centerY) / axes.width
            val y = axes.localY(edited.centerX, edited.centerY) / axes.height
            val w = edited.width / axes.width
            val h = edited.height / axes.height
            val angle = Math.IEEEremainder(edited.angleDegrees - axes.angleDegrees, 360.0)
            return (if (base.width >= base.height) BandAdjustment(x, y, w, h, angle)
            else BandAdjustment(y, -x, h, w, angle)).takeIf { it.valid }
        }

        private fun PixelRect.usable() = width > 0 && height > 0 && angleDegrees.isFinite()

        private fun RotatedRect.usable() =
            centerX.isFinite() && centerY.isFinite() && width.isFinite() && height.isFinite() &&
                    width >= 1 && height >= 1 && angleDegrees.isFinite()
    }
}

/**
 * 布局由所在目录区分，采色角色、实际模型、视觉状态和局部边段共同确定一项修正。
 */
data class BandAdjustmentKey(val type: String, val model: String, val state: String, val edge: String)

/**
 * 自动选中的亮带及本帧投影的遮挡物。修正只参与采色，不修改输入区域。
 */
class BandProjection internal constructor(
    private val model: String,
    private val center: LayoutPixel,
    private val rotation: Double,
    private val exclusions: List<LayoutPolygon>,
    private val span: ClosedFloatingPointRange<Double>?,
) {
    internal fun key(type: String, state: String, band: PixelRect): BandAdjustmentKey {
        // 由长轴外法线在模型局部坐标中的方向识别边段，手牌扇形倾角不参与键。
        val tangent = Math.toRadians(band.angleDegrees)
        val normal = if (band.width >= band.height) tangent + PI / 2 else tangent
        val dx = band.left + band.width / 2.0 - center.x
        val dy = band.top + band.height / 2.0 - center.y
        val outward = if (cos(normal) * dx + sin(normal) * dy < 0) normal + PI else normal
        val sector = ((outward - Math.toRadians(rotation)) * 4 / PI).roundToInt()
        return BandAdjustmentKey(type, model, state, edges[Math.floorMod(sector, edges.size)])
    }

    internal fun visible(band: PixelRect): Boolean {
        if (span != null && band.left + band.width / 2.0 !in span) return false
        val rect = band.rotatedRect()
        val shape = LayoutPolygon(rect.corners().map { (x, y) -> LayoutPixel(x, y) })
        // 与 BorderCoverage 一样以像素中心为准，矩形外接框相交不等于采到了遮挡物。
        for (mask in exclusions) {
            if (!shape.intersects(mask)) continue
            val left = maxOf(shape.bounds.left, mask.bounds.left)
            val right = minOf(shape.bounds.right, mask.bounds.right)
            val top = maxOf(shape.bounds.top, mask.bounds.top)
            val bottom = minOf(shape.bounds.bottom, mask.bounds.bottom)
            for (y in top until bottom) for (x in left until right) {
                if (rect.containsPixel(x, y) && mask.contains(LayoutPixel(x + 0.5, y + 0.5))) return false
            }
        }
        return true
    }

    private companion object {
        val edges = listOf("RIGHT", "BOTTOM_RIGHT", "BOTTOM", "BOTTOM_LEFT", "LEFT", "TOP_LEFT", "TOP", "TOP_RIGHT")
    }
}
