package club.xiaojiawei.hs.common.geometry

/**
 * 边框和原画采样区在当前画面中的位置。
 * @author 肖嘉威
 * @date 2026/12/10 16:19
 */
data class BorderSamplingRegion(
    val rect: RelativeRect,
    val space: BorderCoordinateSpaceEnum,
    val anchor: String? = null,
    val node: String? = null,
) {
    init {
        require(space.validRegion(rect.left, rect.top, rect.right, rect.bottom, rect.angleDegrees)) {
            "边框采样区域无效"
        }
        require(node == null || anchor != null && node.isNotBlank()) { "采样节点需要控件锚点" }
        require(anchor == null || anchor.isNotBlank() && space != BorderCoordinateSpaceEnum.GAME) {
            "控件采样区域需要局部坐标"
        }
    }

    val needsObjectBounds get() = anchor == null && space != BorderCoordinateSpaceEnum.GAME

    fun pixels(content: CoordinateTransform, bounds: PixelRect?, locator: GameLayoutLocator?): PixelRect? {
        val reference = if (anchor == null) bounds else locator?.controlVisualBounds(anchor, node) ?: return null
        if (space != BorderCoordinateSpaceEnum.GAME && reference == null) return null
        return space.toPixels(rect, content, reference)
    }
}
