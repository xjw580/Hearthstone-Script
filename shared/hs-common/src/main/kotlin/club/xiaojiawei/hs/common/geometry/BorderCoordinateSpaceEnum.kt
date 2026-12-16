package club.xiaojiawei.hs.common.geometry

/**
 * 边框采样区域的坐标换算
 * @author 肖嘉威
 * @date 2026/12/4 09:49
 */
enum class BorderCoordinateSpaceEnum {
    GAME, OBJECT;

    fun validRegion(left: Double?, top: Double?, right: Double?, bottom: Double?, angleDegrees: Double): Boolean {
        fun valid(value: Double?) = value == null || value.isFinite() && when (this) {
            GAME -> value in -0.5..0.5
            OBJECT -> true
        }
        return valid(left) && valid(top) && valid(right) && valid(bottom) && angleDegrees.isFinite() &&
                (left == null || right == null || left < right) && (top == null || bottom == null || top < bottom)
    }

    fun toGame(region: RelativeRect, bounds: RelativeRect?, content: CoordinateTransform? = null): RelativeRect {
        val game = gameTransform(bounds).convert(region, gameCoordinates)
        if (this != OBJECT || bounds == null || bounds.angleDegrees == 0.0) return game
        val transform = requireNotNull(content)
        return transform.normalize(followObject(transform.rotatedRect(game), transform.rotatedRect(bounds)))
    }

    fun fromGame(region: RelativeRect, bounds: RelativeRect?, content: CoordinateTransform? = null): RelativeRect {
        if (this != OBJECT || bounds == null || bounds.angleDegrees == 0.0) {
            return gameCoordinates.convert(region, gameTransform(bounds))
        }
        val transform = requireNotNull(content)
        val parent = transform.rotatedRect(bounds)
        val child = transform.rotatedRect(region)
        val game = transform.normalize(child.copy(
            centerX = parent.centerX + parent.localX(child.centerX, child.centerY),
            centerY = parent.centerY + parent.localY(child.centerX, child.centerY),
            angleDegrees = (child.angleDegrees % 360) - (parent.angleDegrees % 360),
        ))
        return gameCoordinates.convert(game, gameTransform(bounds))
    }

    fun toPixels(region: RelativeRect, content: CoordinateTransform, bounds: PixelRect?): PixelRect = when (this) {
        GAME -> content.pixelRect(region)
        OBJECT -> {
            val parent = requireNotNull(bounds) { "尚未定位检测对象" }
            val transform = CoordinateTransform.content(parent)
            if (parent.angleDegrees == 0.0) transform.pixelRect(region)
            else followObject(transform.rotatedRect(region), parent.rotatedRect()).roundedPixels()
        }
    }

    fun fromPixels(region: PixelRect, content: CoordinateTransform, bounds: PixelRect?): RelativeRect = when (this) {
        GAME -> content.normalize(region)
        OBJECT -> fromGame(content.normalize(region), content.normalize(requireNotNull(bounds)), content)
    }

    private fun followObject(child: RotatedRect, parent: RotatedRect): RotatedRect {
        val (x, y) = parent.point(child.centerX - parent.centerX, child.centerY - parent.centerY)
        return child.copy(centerX = x, centerY = y, angleDegrees = (child.angleDegrees % 360) + (parent.angleDegrees % 360))
    }

    private fun gameTransform(bounds: RelativeRect?): CoordinateTransform {
        if (this == GAME) return gameCoordinates
        val rect = requireNotNull(bounds) { "尚未定位检测对象" }
        val x = (rect.left + rect.right) / 2
        val y = (rect.top + rect.bottom) / 2
        return CoordinateTransform(x, y, rect.right - rect.left, rect.bottom - rect.top)
    }

    companion object {
        private val gameCoordinates = CoordinateTransform(0.0, 0.0, 1.0, 1.0)
    }
}
