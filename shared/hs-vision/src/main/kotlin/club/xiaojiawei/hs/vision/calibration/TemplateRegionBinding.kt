package club.xiaojiawei.hs.vision.calibration

import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.RelativeRect

/**
 * 将模板选区定位到资源节点或控件的局部范围。
 * @author 肖嘉威
 * @date 2026/12/9 23:44
 */
data class TemplateRegionBinding(val anchor: String, val node: String?, val localRect: RelativeRect?) {
    init {
        require(anchor.isNotBlank() && (node == null || node.isNotBlank())) { "模板资源锚点无效" }
        require(node != null || localRect != null) { "模板锚点缺少局部选区" }
        if (localRect != null) {
            require(
                listOf(localRect.left, localRect.top, localRect.right, localRect.bottom, localRect.angleDegrees)
                    .all(Double::isFinite) && localRect.left < localRect.right && localRect.top < localRect.bottom
            ) { "模板局部选区无效" }
        }
    }

    fun project(locator: GameLayoutLocator?): PixelRect? {
        if (locator == null) return null
        val area = if (localRect == null) locator.controlVisualBounds(anchor, node) ?: return null
        else locator.templateCoordinates(anchor, node)?.pixelRect(localRect) ?: return null
        return area.takeIf(locator.viewport.bounds::contains)
    }

    fun forHeroPower(control: String?): TemplateRegionBinding =
        if (control == null || control == anchor || anchor != "match.friendly_hero_power") this
        else copy(anchor = control)

    fun relativeTo(locator: GameLayoutLocator?, area: PixelRect): TemplateRegionBinding? =
        fromPixels(locator, anchor, node, area)

    companion object {
        fun resolve(
            binding: TemplateRegionBinding?, locator: GameLayoutLocator?, rect: RelativeRect?,
            coordinates: CoordinateTransform, crop: PixelRect, dx: Int = 0, dy: Int = 0,
        ): PixelRect? {
            val area = if (binding != null) binding.project(locator) ?: return null
            else coordinates.pixelRect(rect ?: return null).translated(dx, dy)
            return area.takeIf(crop::contains)
        }

        fun fromPixels(
            locator: GameLayoutLocator?,
            anchor: String,
            node: String?,
            area: PixelRect
        ): TemplateRegionBinding? {
            val coordinates = locator?.templateCoordinates(anchor, node) ?: return null
            if (!locator.viewport.bounds.contains(area)) return null
            return TemplateRegionBinding(anchor, node, coordinates.normalize(area))
        }
    }
}
