package club.xiaojiawei.hs.app.plugin

import com.fasterxml.jackson.annotation.JsonInclude
import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.consts.LARGE_SCREEN_DIR
import club.xiaojiawei.hs.app.consts.visualSourceRoot
import club.xiaojiawei.hs.automation.ActionSources
import club.xiaojiawei.hs.common.geometry.BandAdjustment
import club.xiaojiawei.hs.common.geometry.BandAdjustmentKey
import club.xiaojiawei.hs.common.geometry.BandAdjustments
import club.xiaojiawei.hs.common.geometry.BorderCoordinateSpaceEnum
import club.xiaojiawei.hs.common.geometry.BorderSamplingRegion
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.PixelRect
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong

/**
 * 来源与目标边框规则的读取与校验
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
class BorderRules(val directory: Path = LARGE_SCREEN_DIR.resolve("border-rules/json")) {
    private val mapper = jacksonObjectMapper()
    private val changes = AtomicLong()
    val revision: Long get() = changes.get()
    internal val adjustmentPath = directory.resolve(BandAdjustments.FILE_NAME)
    private var adjustments: Result<BandAdjustments>? = null

    @Synchronized
    internal fun adjustmentTable(): Result<BandAdjustments> {
        adjustments?.let { return it }
        val table = try {
            Result.success(
                if (Files.notExists(adjustmentPath)) BandAdjustments.EMPTY
                else BandAdjustments.decode(Files.readString(adjustmentPath))
            )
        } catch (failure: IOException) {
            Result.failure(failure)
        }
        adjustments = table
        return table
    }

    fun adjustmentKey(
        type: BorderObjectTypeEnum, located: GameLayoutLocator.Located,
        state: BorderVisualStateEnum = BorderVisualStateEnum.NORMAL,
    ): BandAdjustmentKey? = located.adjustmentKey(type.name, state.name)

    fun readAdjustment(key: BandAdjustmentKey): BandAdjustment? = adjustmentTable().getOrThrow()[key]

    @Synchronized
    internal fun invalidate() {
        adjustments = null
        changes.incrementAndGet()
    }

    internal fun sampleBand(
        type: BorderObjectTypeEnum, located: GameLayoutLocator.Located, viewport: PixelRect,
        state: BorderVisualStateEnum = BorderVisualStateEnum.NORMAL,
    ): PixelRect? = adjustmentTable().getOrNull()?.sample(located, type.name, state.name, viewport)

    internal fun path(type: BorderObjectTypeEnum, candidateCount: Int? = null): Path {
        val name = type.id
        if (!type.usesCandidateCount) return directory.resolve("$name.json")
        val count = DiscoverChoiceLayout.borderSuffix(requireNotNull(candidateCount) { "${type.label}需要候选数量" })
        return directory.resolve("${name}_$count.json")
    }

    fun readDraft(type: BorderObjectTypeEnum, candidateCount: Int? = null): BorderRuleDraft {
        val draft = read(path(type, candidateCount), type.coordinateSpace)
        return if (type.sourceSamplingOnly && draft.colors.isEmpty()) draft.copy(
            colors = mapOf(BorderSignalEnum.READY to BorderColorDraft(80.0, 150.0, .5, 1.0, .6, 1.0, .18))
        ) else draft
    }

    fun readHandDraft(type: BorderObjectTypeEnum, key: HandBorderKey): BorderRuleDraft {
        val draft = read(handPath(type, key), BorderCoordinateSpaceEnum.GAME)
        return draft.copy(artworkRegion = draft.artworkRegion?.takeIf { it.coordinateSpace == BorderCoordinateSpaceEnum.OBJECT })
    }

    private fun read(path: Path, space: BorderCoordinateSpaceEnum): BorderRuleDraft {
        if (!Files.exists(path)) return BorderRuleDraft(coordinateSpace = space)
        val tree = mapper.readTree(path.toFile())
        if (tree.path("format").asInt() !in 2..FORMAT || tree.path("coordinateSpace").asText() != space.name)
            throw IOException("规则格式或坐标系不匹配，请重新配置")
        val draft = mapper.treeToValue(tree, BorderRuleDraft::class.java).also(::validatePresent)
        return draft.copy(source = draft.source?.let {
            visualSourceRoot(directory.resolve("../..")).resolve(it).normalize().toString()
        })
    }

    fun load(
        type: BorderObjectTypeEnum, shape: TargetBorderShapeEnum? = null,
        state: BorderVisualStateEnum = BorderVisualStateEnum.NORMAL, candidateCount: Int? = null
    ): BorderProfile {
        if (type.isHand) throw BorderRuleIncompleteException("手牌规则必须指定数量和位置")
        if (type.hasSourceShapes) {
            val selectedShape = shape
                ?: if (type == BorderObjectTypeEnum.LOCATION) TargetBorderShapeEnum.LOCATION else TargetBorderShapeEnum.MINION
            val sampling = readDraft(type).sourceShapes[selectedShape]
                ?: throw BorderRuleIncompleteException("来源 ${selectedShape.label} ${state.label}：缺少采色规则")
            return samplingProfile(type, selectedShape, state, sampling)
        }
        try {
            return profile(type, readDraft(type, candidateCount), shape)
        } catch (failure: BorderRuleIncompleteException) {
            throw BorderRuleIncompleteException("来源 ${type.label} ${state.label}：${failure.message}")
        }
    }

    fun loadHand(type: BorderObjectTypeEnum, key: HandBorderKey): BorderProfile {
        try {
            val draft = readHandDraft(type, key)
            return colorProfile(type, draft)
        } catch (failure: BorderRuleIncompleteException) {
            val role = if (type.isTarget) "目标" else "来源"
            throw BorderRuleIncompleteException("$role 手牌 无圣盾且无免疫：数量=${key.count}，位置=${key.slot}，${failure.message}")
        }
    }

    fun loadTarget(
        type: BorderObjectTypeEnum, shape: TargetBorderShapeEnum, handKey: HandBorderKey? = null,
        state: BorderVisualStateEnum = BorderVisualStateEnum.NORMAL
    ): BorderProfile {
        if (shape == TargetBorderShapeEnum.HAND_CARD) {
            val key = handKey ?: throw BorderRuleIncompleteException("目标手牌必须指定数量和位置")
            return loadHand(BorderObjectTypeEnum.TARGET, key)
        }
        val draft = readDraft(type)
        val selected = draft.targetShapes?.get(shape)
            ?: throw BorderRuleIncompleteException("目标 ${shape.label} ${state.label}：缺少采色规则")
        return samplingProfile(BorderObjectTypeEnum.TARGET, shape, state, selected)
    }

    fun samplingProfile(
        type: BorderObjectTypeEnum, shape: TargetBorderShapeEnum,
        state: BorderVisualStateEnum, sampling: TargetBorderRuleDraft
    ): BorderProfile {
        require(state in shape.visualStates) { "${shape.label}不支持${state.label}" }
        val role = if (type.isTarget) "目标" else "来源"
        try {
            val colors = sampling.colorsFor(state).filterKeys { it in type.requiredSignals }
            return colorProfile(
                type,
                BorderRuleDraft(colors = colors),
            )
        } catch (failure: BorderRuleIncompleteException) {
            throw BorderRuleIncompleteException("$role ${shape.label} ${state.label}：${failure.message}")
        }
    }

    internal fun profile(
        type: BorderObjectTypeEnum,
        draft: BorderRuleDraft,
        shape: TargetBorderShapeEnum? = null
    ): BorderProfile {
        return if (type.geometryOnly) {
            val geometry = geometry(type, draft, shape)
            BorderProfile(emptyMap(), geometry.artworkRegion)
        } else colorProfile(type, draft)
    }

    internal fun colorProfile(type: BorderObjectTypeEnum, draft: BorderRuleDraft): BorderProfile {
        validatePresent(draft)
        val required = type.requiredSignals
        if (!draft.colors.keys.containsAll(required)) throw BorderRuleIncompleteException("缺少颜色规则：${(required - draft.colors.keys).joinToString { it.label }}")
        val colors = draft.colors.filterKeys { it in required }.mapValues { (signal, value) ->
            fun number(value: Double?, name: String) = value
                ?: throw BorderRuleIncompleteException("缺少 ${signal.label} 的 $name")
            BorderColor(
                number(value.hueMin, "色相下限"), number(value.hueMax, "色相上限"),
                number(value.saturationMin, "饱和度下限"), number(value.saturationMax, "饱和度上限"),
                number(value.valueMin, "亮度下限"), number(value.valueMax, "亮度上限"),
                number(value.minCoverage, "最小覆盖率")
            )
        }
        if (type.isTarget) {
            val missing = setOf(BorderSignalEnum.ALLOWED, BorderSignalEnum.FORBIDDEN) - colors.keys
            if (missing.isNotEmpty()) throw BorderRuleIncompleteException("缺少边框规则：${missing.joinToString { it.label }}")
        } else if (BorderSignalEnum.READY !in colors && BorderSignalEnum.CONDITION !in colors)
            throw BorderRuleIncompleteException("至少配置可操作或条件满足颜色")
        return BorderProfile(colors)
    }

    fun loadObjectGeometry(type: BorderObjectTypeEnum, shape: TargetBorderShapeEnum? = null): BorderObjectGeometry {
        if (type.isHand) throw BorderRuleIncompleteException("手牌原画区域必须指定数量和位置")
        return geometry(type, readDraft(type), shape)
    }

    fun loadHandObjectGeometry(type: BorderObjectTypeEnum, key: HandBorderKey): BorderObjectGeometry =
        geometry(type, readHandDraft(type, key), null)

    private fun geometry(
        type: BorderObjectTypeEnum,
        draft: BorderRuleDraft,
        shape: TargetBorderShapeEnum?
    ): BorderObjectGeometry {
        val artwork = if (shape != null && draft.artworkShapes.containsKey(shape)) draft.artworkShapes[shape]
        else draft.artworkRegion
        if (artwork == null && draft.coordinateSpace != BorderCoordinateSpaceEnum.OBJECT && !type.isHand && !type.isTarget)
            throw BorderRuleIncompleteException("缺少原画识别区域：${type.label}")
        return BorderObjectGeometry(artwork?.samplingRegion(draft.coordinateSpace))
    }

    internal fun handPath(type: BorderObjectTypeEnum, key: HandBorderKey): Path {
        require(type.isHand || type.isTarget) { "手牌规则仅适用于手牌来源或目标" }
        return directory.resolve(if (type.isTarget) "target_hand" else "hand_card")
            .resolve(key.count.toString()).resolve("${key.slot}.json")
    }

    fun status(type: BorderObjectTypeEnum): ConfigurationStatus = status(path(type)) {
        if (type.isTarget) {
            val shapes = readDraft(type).targetShapes.orEmpty()
            if (shapes.isEmpty()) throw BorderRuleIncompleteException("未配置目标形态")
            shapes.keys.forEach { shape -> shape.visualStates.forEach { loadTarget(type, shape, state = it) } }
        } else if (type.hasSourceShapes) {
            val shapes = if (type == BorderObjectTypeEnum.LOCATION) listOf(TargetBorderShapeEnum.LOCATION)
            else listOf(TargetBorderShapeEnum.MINION, TargetBorderShapeEnum.TAUNT_MINION)
            shapes.forEach { shape -> shape.visualStates.forEach { load(type, shape, it) } }
        } else load(type)
    }

    fun handStatus(type: BorderObjectTypeEnum, key: HandBorderKey): ConfigurationStatus =
        status(handPath(type, key)) { loadHand(type, key) }

    private fun status(path: Path, load: () -> Unit): ConfigurationStatus {
        if (!Files.exists(path)) return ConfigurationStatus(ConfigurationStateEnum.UNCONFIGURED, "未配置")
        return try {
            load()
            ConfigurationStatus(ConfigurationStateEnum.READY, "已配置")
        } catch (failure: BorderRuleIncompleteException) {
            ConfigurationStatus(ConfigurationStateEnum.INCOMPLETE, failure.message.orEmpty())
        } catch (failure: JsonProcessingException) {
            ConfigurationStatus(ConfigurationStateEnum.INVALID, "配置文件格式无效：${failure.originalMessage}")
        } catch (failure: IOException) {
            ConfigurationStatus(ConfigurationStateEnum.INVALID, failure.message.orEmpty())
        }
    }

    internal fun validatePresent(draft: BorderRuleDraft) {
        fun region(region: BorderRegionDraft?) {
            if (region == null) return
            val space = region.coordinateSpace ?: draft.coordinateSpace
            if (region.node != null && (region.anchor == null || region.node.isBlank()) ||
                region.anchor != null && (region.anchor.isBlank() || space == BorderCoordinateSpaceEnum.GAME)
            )
                throw IOException("采样区域的控件锚点、节点或坐标系无效")
            if (!space.validRegion(region.left, region.top, region.right, region.bottom, region.angleDegrees))
                throw IOException("采样区域坐标超出范围或宽高无效")
        }
        region(draft.artworkRegion)
        draft.artworkShapes.values.forEach(::region)
        (draft.sourceShapes.entries + draft.targetShapes.orEmpty().entries).forEach { (shape, value) ->
            validatePresent(BorderRuleDraft(colors = value.colors))
            value.hues.keys.forEach { state ->
                if (state !in shape.visualStates || state == BorderVisualStateEnum.NORMAL)
                    throw IOException("形态或色相状态无效：${shape.label} ${state.label}")
                validatePresent(BorderRuleDraft(colors = value.colorsFor(state)))
            }
        }
        fun bounded(value: Double?, maximum: Double) {
            if (value != null && (!value.isFinite() || value !in 0.0..maximum))
                throw IOException("颜色参数须在 0～$maximum 内")
        }
        draft.colors.values.forEach { color ->
            bounded(color.hueMin, 360.0); bounded(color.hueMax, 360.0)
            listOf(color.saturationMin, color.saturationMax, color.valueMin, color.valueMax, color.minCoverage)
                .forEach { bounded(it, 1.0) }
            if (color.saturationMin != null && color.saturationMax != null && color.saturationMin > color.saturationMax ||
                color.valueMin != null && color.valueMax != null && color.valueMin > color.valueMax
            )
                throw IOException("饱和度和亮度下限不能大于上限")
            if (color.minCoverage == 0.0) throw IOException("最小覆盖率须大于 0")
        }
    }

    companion object {
        const val FORMAT = 3
        val shared by lazy { BorderRules() }
    }
}

/**
 * 边框规则尚未具备检测所需的完整参数
 * @author 肖嘉威
 * @date 2026/10/28 22:08
 */
class BorderRuleIncompleteException(message: String) : ActionSources.IncompleteBorderRule(message)

/**
 * 边框规则对应的对象类型
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
enum class BorderObjectTypeEnum(val label: String, val isTarget: Boolean = false) {
    HAND_CARD("手牌"), FRIENDLY_MINION("战场"), LOCATION("地标"), HERO("英雄"), HERO_POWER("单英雄技能"),
    TAVERN_PRIMARY_POWER("酒馆双技能：主技能"), TAVERN_ADDITIONAL_POWER("酒馆双技能：次技能"),
    TARGET("指向目标", true), BATTLEGROUNDS_SHOP_SPELL("商店法术"), RIVAL_HERO("对方英雄"),
    TAVERN_REFRESH("酒馆刷新"), TAVERN_FREEZE("酒馆冻结"), TAVERN_UPGRADE("酒馆升级"),
    TAVERN_BUTTON("酒馆机制按钮"),
    DISCOVER("发现"), CHOOSE_ONE("抉择就绪"), TRINKET("饰品选择"),
    BATTLEGROUNDS_HERO_CHOICE("酒馆战棋英雄选择"), EQUIPPED_TRINKET("已装备饰品"), RIVAL_HERO_POWER("对方英雄技能");

    val id = name.lowercase()
    val usesCandidateCount get() = this == DISCOVER || this == TRINKET
    val positionOnly get() = this == BATTLEGROUNDS_HERO_CHOICE || this == EQUIPPED_TRINKET || this == RIVAL_HERO_POWER
    val geometryOnly get() = positionOnly || this == BATTLEGROUNDS_SHOP_SPELL || this == RIVAL_HERO
    val supportsTargetShapes get() = isTarget
    val isHand get() = this == HAND_CARD
    val requiredSignals: Set<BorderSignalEnum>
        get() = when {
            isTarget -> setOf(BorderSignalEnum.ALLOWED, BorderSignalEnum.FORBIDDEN)
            isHand || this == HERO_POWER || this == TAVERN_PRIMARY_POWER || this == TAVERN_ADDITIONAL_POWER ->
                setOf(BorderSignalEnum.READY, BorderSignalEnum.CONDITION)
            else -> setOf(BorderSignalEnum.READY)
        }
    val hasSourceShapes get() = this == FRIENDLY_MINION || this == LOCATION
    val sourceSamplingOnly
        get() = this in setOf(
            TAVERN_REFRESH, TAVERN_FREEZE, TAVERN_UPGRADE, TAVERN_BUTTON, TAVERN_PRIMARY_POWER, TAVERN_ADDITIONAL_POWER,
            DISCOVER, CHOOSE_ONE, TRINKET
        )
    val coordinateSpace
        get() = when (this) {
            FRIENDLY_MINION, LOCATION, BATTLEGROUNDS_SHOP_SPELL, HERO, HERO_POWER, RIVAL_HERO,
            BATTLEGROUNDS_HERO_CHOICE, EQUIPPED_TRINKET, RIVAL_HERO_POWER -> BorderCoordinateSpaceEnum.OBJECT
            else -> BorderCoordinateSpaceEnum.GAME
        }

    override fun toString() = label
}

/**
 * 手牌数量及从左至右的一基位置
 * @author 肖嘉威
 * @date 2026/10/29 10:34
 */
data class HandBorderKey(val count: Int, val slot: Int) {
    init {
        require(count in 1..10 && slot in 1..count) { "手牌位置必须位于对应数量内" }
    }
}

/**
 * 边框颜色表达的交互状态
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
enum class BorderSignalEnum(val label: String) {
    READY("可操作"), NOT_READY("不可操作"), CONDITION("条件满足"), ALLOWED("目标允许"), FORBIDDEN("目标禁止");

    override fun toString() = label
}

/**
 * 允许缺少数值的边框制作草稿
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class BorderRuleDraft(
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val regions: List<BorderRegionDraft> = emptyList(),
    val colors: Map<BorderSignalEnum, BorderColorDraft> = emptyMap(),
    val artworkRegion: BorderRegionDraft? = null,
    val targetShapes: Map<TargetBorderShapeEnum, TargetBorderRuleDraft>? = null,
    val source: String? = null,
    val artworkShapes: Map<TargetBorderShapeEnum, BorderRegionDraft?> = emptyMap(),
    val coordinateSpace: BorderCoordinateSpaceEnum = BorderCoordinateSpaceEnum.GAME,
    val format: Int = BorderRules.FORMAT,
    val sourceShapes: Map<TargetBorderShapeEnum, TargetBorderRuleDraft> = emptyMap(),
)

/**
 * 规则坐标系中的区域草稿
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class BorderRegionDraft(
    val left: Double? = null, val right: Double? = null,
    val top: Double? = null, val bottom: Double? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val angleDegrees: Double = 0.0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val coordinateSpace: BorderCoordinateSpaceEnum? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val anchor: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val node: String? = null,
) {
    @get:JsonIgnore
    val complete get() = listOf(left, right, top, bottom).all { it != null }
    fun rect(name: String = "区域"): GameRect = GameRect(
        left ?: throw BorderRuleIncompleteException("缺少 $name 左坐标"),
        right ?: throw BorderRuleIncompleteException("缺少 $name 右坐标"),
        top ?: throw BorderRuleIncompleteException("缺少 $name 上坐标"),
        bottom ?: throw BorderRuleIncompleteException("缺少 $name 下坐标"),
        angleDegrees,
    )

    fun samplingRegion(defaultSpace: BorderCoordinateSpaceEnum) =
        BorderSamplingRegion(rect("采样区域").relativeRect(), coordinateSpace ?: defaultSpace, anchor, node)
}

/**
 * HSV 范围和覆盖率草稿；色相下限大于上限表示跨零
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class BorderColorDraft(
    val hueMin: Double? = null, val hueMax: Double? = null,
    val saturationMin: Double? = null, val saturationMax: Double? = null,
    val valueMin: Double? = null, val valueMax: Double? = null, val minCoverage: Double? = null
)

/**
 * 已验证的边框检测规则
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class BorderProfile(
    val colors: Map<BorderSignalEnum, BorderColor>,
    val artworkRegion: BorderSamplingRegion? = null,
)

/**
 * 对象原画区域
 * @author 肖嘉威
 * @date 2026/10/30 01:42
 */
data class BorderObjectGeometry(val artworkRegion: BorderSamplingRegion?)

typealias BorderColor = club.xiaojiawei.hs.vision.BorderColor

/**
 * 确认素材的配置完成状态
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
enum class ConfigurationStateEnum { UNCONFIGURED, INCOMPLETE, READY, INVALID, UNSUPPORTED }

/**
 * 配置状态及待补充原因
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class ConfigurationStatus(val state: ConfigurationStateEnum, val detail: String)

typealias TargetBorderShapeEnum = club.xiaojiawei.hs.automation.TargetBorderShapeEnum

/**
 * 各形态的基础颜色与状态采色规则
 * @author 肖嘉威
 * @date 2026/10/30 10:34
 */
data class TargetBorderRuleDraft(
    val colors: Map<BorderSignalEnum, BorderColorDraft> = emptyMap(),
    val hues: Map<BorderVisualStateEnum, Map<BorderSignalEnum, BorderHueDraft>> = emptyMap()
) {
    fun colorsFor(state: BorderVisualStateEnum): Map<BorderSignalEnum, BorderColorDraft> {
        if (state == BorderVisualStateEnum.NORMAL) return colors
        return colors.mapValues { (signal, color) ->
            val rule = hues[state]?.get(signal)
            color.copy(
                hueMin = rule?.min, hueMax = rule?.max,
                saturationMin = rule?.saturationMin ?: color.saturationMin,
                saturationMax = rule?.saturationMax ?: color.saturationMax,
                valueMin = rule?.valueMin ?: color.valueMin, valueMax = rule?.valueMax ?: color.valueMax,
                minCoverage = rule?.minCoverage ?: color.minCoverage,
            )
        }
    }
}

typealias BorderVisualStateEnum = club.xiaojiawei.hs.automation.BorderVisualStateEnum

/**
 * 状态色相及叠色参数，未单独标定的饱和度、亮度和覆盖率沿用基础值。
 * @author 肖嘉威
 * @date 2026/11/13 09:54
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class BorderHueDraft(
    val min: Double? = null, val max: Double? = null,
    val saturationMin: Double? = null, val saturationMax: Double? = null,
    val valueMin: Double? = null, val valueMax: Double? = null, val minCoverage: Double? = null,
)
