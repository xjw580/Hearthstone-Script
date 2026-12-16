package club.xiaojiawei.hs.common.geometry

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.io.InputStream

/**
 * 读取从客户端资源提取的布局节点和页面控件绑定。
 * @author 肖嘉威
 * @date 2026/12/9 22:06
 */
class GameLayoutData private constructor(
    private val resources: JsonNode,
    private val controls: JsonNode,
    private val phoneCalibration: JsonNode,
) {
    private val locators = LinkedHashMap<Pair<VisualLayoutEnum, LayoutViewport>, GameLayoutLocator>(4, .75f, true)

    fun resource(name: String): JsonNode? = resources.get(name)

    fun control(id: String): JsonNode? = controls.get(id)

    internal fun phoneParameter(name: String): JsonNode = phoneCalibration.required(name)

    @Synchronized
    fun locator(layout: VisualLayoutEnum, viewport: LayoutViewport): GameLayoutLocator {
        val key = layout to viewport
        locators[key]?.let { return it }
        if (locators.size == 4) locators.remove(locators.keys.first())
        return GameLayoutLocator(this, layout, viewport).also { locators[key] = it }
    }

    companion object {
        const val RELATIVE_PATH = "visual-templates/game-layout.json"

        private val mapper = ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

        fun read(input: InputStream): GameLayoutData {
            val root = mapper.readTree(input)
            val resources = root?.get("resources")?.takeIf(JsonNode::isObject)
                ?: throw IOException("布局资源无效")
            val controls = root.get("controls")?.takeIf(JsonNode::isObject)
                ?: throw IOException("布局控件绑定无效")
            return GameLayoutData(resources, controls, root.path("phoneCalibration"))
        }
    }
}
