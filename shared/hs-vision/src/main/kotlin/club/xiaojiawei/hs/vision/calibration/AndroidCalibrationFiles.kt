package club.xiaojiawei.hs.vision.calibration

import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.RelativeRect
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.Reader

/**
 * 读取结果模板的 JSON 定义。
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
object AndroidCalibrationFiles {
    private val mapper = ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun readResultTemplate(reader: Reader): AndroidResultTemplate {
        val root = readObject(reader)
        require(root.string("kind") == "RESULT") { "结果模板类型无效" }
        val regions = root.required("regions")
        require(regions.isArray) { "结果模板检测区域无效" }
        val anchor = root.optionalObject("anchor")?.let { PixelPoint(it.int("x"), it.int("y")) }
        return AndroidResultTemplate(
            regions.map { entry ->
                val binding = entry.regionBinding()
                AndroidResultTemplate.Region(
                    if (binding == null) entry.required("rect").relativeRect() else null,
                    entry.number("threshold"), entry.string("template"), binding,
                    entry.optionalObject("verificationRect")?.relativeRect(),
                )
            },
            anchor, root.get("id")?.textValue(), root.get("name")?.textValue(),
            root.get("label")?.textValue(), root.get("source")?.textValue(),
        )
    }

    fun readObjectSearchBinding(reader: Reader): TemplateRegionBinding? =
        readObject(reader).optionalObject("searchBinding")?.regionBinding()

    private fun JsonNode.regionBinding(): TemplateRegionBinding? {
        if (!has("anchor")) return null
        require(!has("coordinateSpace") || string("coordinateSpace") == "OBJECT") { "模板资源坐标类型无效" }
        return TemplateRegionBinding(
            string("anchor"), if (has("node")) string("node") else null,
            optionalObject("rect")?.relativeRect()
        )
    }

    private fun JsonNode.relativeRect() = RelativeRect(
        number("left"), number("top"), number("right"), number("bottom"),
        if (has("angleDegrees")) number("angleDegrees") else 0.0,
    )

    private fun readObject(reader: Reader): JsonNode {
        val root = mapper.readTree(reader)
        require(root != null && root.isObject) { "结果模板定义须为 JSON 对象" }
        return root
    }

    private fun JsonNode.int(key: String): Int = required(key).let {
        require(it.isIntegralNumber && it.canConvertToInt()) { "结果模板字段须为整数：$key" }
        it.intValue()
    }

    private fun JsonNode.number(key: String): Double = required(key).let {
        require(it.isNumber) { "结果模板字段须为数字：$key" }
        it.doubleValue()
    }

    private fun JsonNode.string(key: String): String = requireNotNull(required(key).textValue()) {
        "结果模板字段须为文本：$key"
    }

    private fun JsonNode.optionalObject(key: String): JsonNode? = get(key)?.takeUnless(JsonNode::isNull)?.also {
        require(it.isObject) { "结果模板字段须为对象：$key" }
    }
}
