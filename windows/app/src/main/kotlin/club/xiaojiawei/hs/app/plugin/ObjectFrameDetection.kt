package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.common.geometry.RelativeRect

/**
 * 自动检测的对象边框及所属战场行
 * @author 肖嘉威
 * @date 2026/11/6 22:21
 */
data class ObjectFrameDetection(
    val rect: RelativeRect,
    val shape: TargetBorderShapeEnum,
    val score: Double,
    val friendly: Boolean,
)
