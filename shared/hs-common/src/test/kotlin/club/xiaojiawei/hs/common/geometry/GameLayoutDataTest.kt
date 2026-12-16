package club.xiaojiawei.hs.common.geometry

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * 验证布局资源文件路径、字段保留和错误输入
 * @author 肖嘉威
 * @date 2026/12/16 00:13
 */
class GameLayoutDataTest {
    @ParameterizedTest
    @ValueSource(strings = ["中文 路径", "with spaces", "布局"])
    fun readsNestedFieldsFromLayoutResource(folder: String, @TempDir root: Path) {
        val path = root.resolve(folder).resolve(GameLayoutData.RELATIVE_PATH)
        Files.createDirectories(path.parent)
        val mapper = ObjectMapper()
        val resource = mapOf("标签" to "确定 按钮", "位置" to listOf(-1, 0, 32), "附加" to emptyMap<String, String>())
        val control = mapOf("key" to "标签", "enabled" to true)
        val document = mapOf("resources" to mapOf("面板" to resource), "controls" to mapOf("button" to control))
        mapper.writeValue(path.toFile(), document)
        val layout = Files.newInputStream(path).use(GameLayoutData::read)
        assertEquals(mapper.valueToTree<com.fasterxml.jackson.databind.JsonNode>(resource), layout.resource("面板"))
        assertEquals(mapper.valueToTree<com.fasterxml.jackson.databind.JsonNode>(control), layout.control("button"))
        assertNull(layout.resource("button"))
        assertNull(layout.control("面板"))
        Files.delete(path)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "null", "{}", "{", "{\"resources\":[]}", "{\"resources\":{},\"controls\":null}", "{\"resources\":{},\"controls\":{}}{}"])
    fun rejectsMissingSectionsAndTrailingPayloads(payload: String) {
        assertThrows(IOException::class.java) { GameLayoutData.read(payload.byteInputStream()) }
    }

    @Test
    fun acceptsEmptyResourceMaps() {
        val layout = GameLayoutData.read("""{"resources":{},"controls":{}}""".byteInputStream())
        assertNull(layout.resource("missing"))
        assertNull(layout.control("missing"))
    }
}
