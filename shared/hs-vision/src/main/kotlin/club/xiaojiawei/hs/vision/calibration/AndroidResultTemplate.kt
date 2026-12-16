package club.xiaojiawei.hs.vision.calibration

import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.RelativeRect

/**
 * 结果模板的检测区域、锚点和素材引用。
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
data class AndroidResultTemplate(
    val regions: List<Region>,
    val anchor: PixelPoint? = null,
    val id: String? = null,
    val name: String? = null,
    val label: String? = null,
    val source: String? = null,
) {
    init {
        require(regions.isNotEmpty()) { "结果模板没有检测区域" }
    }

    data class Region(
        val rect: RelativeRect?,
        val threshold: Double,
        val template: String,
        val binding: TemplateRegionBinding? = null,
        val verificationRect: RelativeRect? = null,
    ) {
        init {
            require(rect != null || binding != null) { "结果模板缺少区域坐标" }
            rect?.let(::requireNormalized)
            verificationRect?.let(::requireNormalized)
            require(threshold in 0.0..1.0) { "结果模板阈值无效" }
            require(template.startsWith("result-templates/mt/") && template.endsWith(".mt") && template.split('/').all {
                it.isNotEmpty() && it != "." && it != ".." && '\\' !in it
            }) {
                "结果模板文件路径无效：$template"
            }
        }
    }

    companion object {
        private fun requireNormalized(rect: RelativeRect) {
            require(
                rect.left >= -0.5 && rect.top >= -0.5 && rect.right <= 0.5 && rect.bottom <= 0.5 &&
                        rect.left < rect.right && rect.top < rect.bottom && rect.angleDegrees.isFinite()
            ) { "标定矩形无效" }
        }
    }
}
