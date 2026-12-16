package club.xiaojiawei.hs.runtime

/**
 * 解析客户端界面日志中的完整字段，区分已加载界面与切换目标。
 * @author 肖嘉威
 * @date 2026/11/26 16:34
 */
data class ScreenModeFields(val current: Boolean, val mode: String, val previous: String? = null) {
    companion object {
        private val fields = Regex("(?:^|\\s)(currMode|nextMode)=([^\\s,]*)")
        private val previousField = Regex("(?:^|\\s)prevMode=([^\\s,]*)")

        fun parse(line: String): List<ScreenModeFields> {
            val seen = mutableSetOf<String>()
            val previous = previousField.findAll(line).singleOrNull()?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
            return fields.findAll(line).map { match ->
                val field = match.groupValues[1]
                require(seen.add(field)) { "LoadingScreen 同行重复字段：$field" }
                val token = match.groupValues[2]
                require(token.isNotEmpty()) { "LoadingScreen 字段为空：$field" }
                val current = field == "currMode"
                ScreenModeFields(current, token, previous.takeIf { current })
            }.toList()
        }
    }
}
