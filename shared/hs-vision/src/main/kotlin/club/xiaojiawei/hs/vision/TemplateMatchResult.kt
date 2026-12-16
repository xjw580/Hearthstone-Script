package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.RotatedRect
/**
 * 图像模板的相似度及位置偏移
 * @author 肖嘉威
 * @date 2026/11/10 10:42
 */
data class TemplateMatchResult(
    /**
     * 是否达到匹配阈值；false 仅表示未检出。
     */
    val matched: Boolean,
    /**
     * 所有模板中的最高相似度，范围 [-1, 1]，越接近 1 越相似。
     */
    val score: Double,
    /**
     * 最佳模板在输入列表中的下标，从 0 开始，保存/加载后顺序不变。
     */
    val templateIndex: Int,
    /**
     * 最佳模板分辨率下相对 rect 的水平偏移，单位为像素，向右为正。
     */
    val offsetX: Int,
    /**
     * 最佳模板分辨率下相对 rect 的垂直偏移，单位为像素，向下为正。
     */
    val offsetY: Int,
    /**
     * 旋转匹配对应的完整截图像素区域。
     */
    val screenRegion: RotatedRect? = null,
)
