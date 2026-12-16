package club.xiaojiawei.hs.common.geometry

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.io.Reader

/**
 * 读取和校验页面控件的相对坐标配置。
 * @author 肖嘉威
 * @date 2026/11/26 17:24
 */
object PageControlSettings {
    private const val IDENTIFIER = "[a-z][a-z0-9]*(?:_[a-z0-9]+)*"
    private val idPattern = Regex("""$IDENTIFIER\.$IDENTIFIER(?:\[(?:0|[1-9][0-9]*)])*""")
    private val mapper = ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun fileName(id: String): String {
        if (!id.matches(idPattern))
            throw IOException("控件 ID 须使用小写的“分组.名称”格式，例如 common.settings 或 deck.position[0]")
        return id.substringBefore('.') + ".json"
    }

    fun read(reader: Reader, sourceName: String): PageControlDocument = read(reader, sourceName) { throw it }

    fun read(reader: Reader, sourceName: String, onInvalidControl: (IOException) -> Unit): PageControlDocument {
        val root = try {
            mapper.readTree(reader)
        } catch (failure: JsonProcessingException) {
            throw IOException("控件配置 JSON 无效：$sourceName", failure)
        }
        val controls = root?.get("controls")?.takeIf(JsonNode::isArray)
            ?: throw IOException("控件列表无效：$sourceName")
        val ids = mutableSetOf<String>()
        val definitions = linkedMapOf<String, PageControlDefinition>()
        for (node in controls) {
            try {
                if (!node.isObject) throw IOException("控件定义无效：$sourceName")
                val id = node.requiredString("id", sourceName)
                if (fileName(id) != sourceName) throw IOException("控件定义与文件名不匹配：$id，$sourceName")
                if (!ids.add(id)) {
                    definitions.remove(id)
                    throw IOException("控件 ID 重复：$id，$sourceName")
                }
                definitions[id] = node.readControl(id)
            } catch (failure: IOException) {
                onInvalidControl(failure)
            }
        }
        return PageControlDocument(definitions.values.toList())
    }

    private fun JsonNode.readControl(id: String): PageControlDefinition {
        val label = requiredString("label", id)
        val space = requiredString("coordinateSpace", id)
        val coordinateSpace = PageCoordinateSpaceEnum.entries.firstOrNull { it.name == space }
            ?: throw IOException("未知控件坐标系：$id，$space")
        val rect = get("rect")?.takeUnless(JsonNode::isNull)?.readRect(id)
        val additionalRects = get("additionalRects")?.let { regions ->
            if (!regions.isArray) throw IOException("候选区域列表无效：$id")
            regions.map { it.readRect(id) }
        }.orEmpty()
        val source = get("source")?.takeUnless(JsonNode::isNull)?.let { requiredString("source", id) }
        return PageControlDefinition(id, label, coordinateSpace, rect, source, additionalRects).also(::validate)
    }

    fun validate(control: PageControlDefinition) {
        if (control.coordinateSpace == PageCoordinateSpaceEnum.PROJECTED && control.rect != null) {
            throw IOException("投影控件不使用固定矩形：${control.id}")
        }
        if (control.rect == null && control.additionalRects.isNotEmpty()) throw IOException("缺少第一个区域：${control.id}")
        control.rect?.let { validateRect(control, it) }
        control.additionalRects.forEach { validateRect(control, it) }
    }

    private fun JsonNode.readRect(id: String): RelativeRect {
        if (!isObject) throw IOException("控件矩形无效：$id")
        return RelativeRect(
            requiredDouble("left", id), requiredDouble("top", id),
            requiredDouble("right", id), requiredDouble("bottom", id),
            if (has("angleDegrees")) requiredDouble("angleDegrees", id) else 0.0,
        )
    }

    private fun validateRect(control: PageControlDefinition, rect: RelativeRect) {
        val coordinates = listOf(rect.left, rect.right, rect.top, rect.bottom)
        if (!rect.angleDegrees.isFinite()) throw IOException("控件角度须为有限值：${control.id}")
        if (coordinates.any { !it.isFinite() } || rect.left >= rect.right || rect.top >= rect.bottom)
            throw IOException("控件坐标须为有限值且具有正宽高：${control.id}")
        if (control.coordinateSpace == PageCoordinateSpaceEnum.CLIENT_TOP_RIGHT_PIXELS) {
            if (rect.right > 0 || rect.top < 0) throw IOException("控件须位于右上角的左下方：${control.id}")
            return
        }
        if (coordinates.any { it !in -0.5..0.5 })
            throw IOException("控件坐标须在 -0.5～0.5 内：${control.id}")
        if (control.coordinateSpace == PageCoordinateSpaceEnum.CLIENT_BOTTOM_RIGHT &&
            (rect.right > 0 || rect.bottom > 0)
        ) throw IOException("控件坐标须位于右下角的左上方：${control.id}")
    }

    private fun JsonNode.requiredString(key: String, context: String): String =
        get(key)?.textValue()?.takeIf(String::isNotBlank)
            ?: throw IOException("控件配置缺少有效的 $key：$context")

    private fun JsonNode.requiredDouble(key: String, id: String): Double {
        val value = get(key)
        if (value != null && value.isNumber) return value.doubleValue()
        return value?.textValue()?.toDoubleOrNull() ?: throw IOException("控件坐标缺少有效的 $key：$id")
    }
}

data class PageControlDocument(val controls: List<PageControlDefinition>)

data class PageControlDefinition(
    val id: String,
    val label: String,
    val coordinateSpace: PageCoordinateSpaceEnum,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val rect: RelativeRect? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val source: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val additionalRects: List<RelativeRect> = emptyList(),
)

enum class PageCoordinateSpaceEnum {
    PROJECTED,
    CONTENT_CENTER,
    CLIENT_BOTTOM_RIGHT,
    CLIENT_TOP_RIGHT_PIXELS;

    fun transform(width: Int, height: Int, content: CoordinateTransform): CoordinateTransform = when (this) {
        PROJECTED -> error("投影控件须通过游戏布局定位")
        CONTENT_CENTER -> content
        CLIENT_BOTTOM_RIGHT -> CoordinateTransform.bottomRight(width, height)
        CLIENT_TOP_RIGHT_PIXELS -> CoordinateTransform(width.toDouble(), 0.0, 1.0, 1.0)
    }
}
