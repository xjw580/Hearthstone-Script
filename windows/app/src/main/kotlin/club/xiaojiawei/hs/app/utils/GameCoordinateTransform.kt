package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.bean.Rect
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.RelativeRect

/**
 * 游戏相对坐标与客户区像素坐标换算
 * @author 肖嘉威
 * @date 2026/11/8 15:55
 */
object GameCoordinateTransform {
    fun rect(rect: GameRect, width: Int, height: Int): Rect =
        rect(rect.relativeRect(), CoordinateTransform.viewport(width, height))

    private fun rect(rect: RelativeRect, transform: CoordinateTransform): Rect =
        Rect(
            transform.x(rect.left), transform.y(rect.top),
            (rect.right - rect.left) * transform.scaleX,
            (rect.bottom - rect.top) * transform.scaleY
        )
}
