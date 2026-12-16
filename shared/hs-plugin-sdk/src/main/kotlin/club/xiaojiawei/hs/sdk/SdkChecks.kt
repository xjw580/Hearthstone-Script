package club.xiaojiawei.hs.sdk

import java.util.Collections
import java.util.LinkedHashMap
import java.util.Objects

/**
 * 面向插件的公共校验与防御性快照工具。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal object SdkChecks {
    fun nonBlank(value: String?, name: String): String {
        val checked = Objects.requireNonNull(value, name)!!
        require(!checked.codePoints().allMatch { Character.isWhitespace(it) }) { "$name must not be blank" }
        return checked
    }
    fun configSnapshot(source: Map<out String?, String?>?): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        Objects.requireNonNull(source, "configSnapshot")!!.forEach { (key, value) ->
            result[nonBlank(key, "configuration key")] = Objects.requireNonNull(value, "configuration value")!!
        }
        return Collections.unmodifiableMap(result)
    }
    fun <T : Any> immutableList(source: Collection<T?>?): List<T> =
        java.util.List.copyOf(Objects.requireNonNull(source)!!.map { Objects.requireNonNull(it)!! })
    fun <T : Any> immutableSet(source: Collection<T?>?): Set<T> =
        java.util.Set.copyOf(Objects.requireNonNull(source)!!.map { Objects.requireNonNull(it)!! })
}
