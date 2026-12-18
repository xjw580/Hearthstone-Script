package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.common.geometry.RelativeRect
import com.fasterxml.jackson.annotation.JsonAlias
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls

/**
 * 确认模板文件的持久化字段
 * @author 肖嘉威
 * @date 2026/11/9 12:23
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class TemplateDocument(
    val id: String,
    @param:JsonAlias("name")
    val label: String,
    val kind: TemplateKindEnum,
    val frameShape: TargetBorderShapeEnum? = null,
    val source: String? = null,
    @param:JsonSetter(nulls = Nulls.AS_EMPTY, contentNulls = Nulls.FAIL)
    val regions: List<TemplateRegionDocument> = emptyList(),
    val searchRect: TemplateStructureRegion? = null,
    val anchor: PixelPoint? = null,
    val searchBinding: TemplateRegionDocument? = null,
)

/**
 * 模板区域的坐标和匹配参数
 * @author 肖嘉威
 * @date 2026/11/9 12:23
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class TemplateRegionDocument(
    val rect: TemplateStructureRegion? = null,
    val threshold: Double? = null,
    val template: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val source: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL, contentNulls = Nulls.FAIL)
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val structureRegions: List<TemplateStructureRegion> = emptyList(),
    val anchor: String? = null,
    val node: String? = null,
    val coordinateSpace: String? = null,
    val sourceAspect: Double? = null,
    val sizeAnchor: String? = null,
    val sourceLayout: VisualLayoutEnum? = null,
    val verificationRect: RelativeRect? = null,
)

/**
 * 模板结构采样区域的持久化坐标
 * @author 肖嘉威
 * @date 2026/11/9 12:23
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class TemplateStructureRegion(
    val left: Double,
    val right: Double,
    val top: Double,
    val bottom: Double,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val angleDegrees: Double = 0.0,
) {
    constructor(rect: GameRect) : this(rect.left, rect.right, rect.top, rect.bottom, rect.angleDegrees)

    fun gameRect() = GameRect(left, right, top, bottom, angleDegrees)
}
