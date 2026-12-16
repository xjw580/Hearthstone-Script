package club.xiaojiawei.hs.host.logging

/**
 * 合并炉石客户端的日志配置。
 * @author 肖嘉威
 * @date 2026/11/27 23:55
 */
object GameLogConfig {
    const val LOG_CONFIG_FILE_NAME = "log.config"
    const val CLIENT_CONFIG_FILE_NAME = "client.config"

    private val lineEnding = Regex("\r\n|\n|\r")
    private val sectionHeader = Regex("""^[ \t]*\[[ \t]*([^]]+?)[ \t]*](?:[ \t]*(?:[;#].*)?)$""")
    private val setting = Regex("""^([ \t]*)([^=;#]+?)([ \t]*=[ \t]*?)([^ \t;#][^;#]*?)?([ \t]*(?:[;#].*)?)$""")
    private val fileLogging = mapOf("LogLevel" to "1", "FilePrinting" to "True", "Verbose" to "True")

    fun enableObservationLogs(source: String): String =
        merge(source, listOf("LoadingScreen", "Power", "GameNetLogger").associateWith { fileLogging })

    fun setFileSizeLimit(source: String, limitKB: Int): String =
        merge(source, mapOf("Log" to mapOf("FileSizeLimit.Int" to limitKB.toString())))

    private fun merge(source: String, sections: Map<String, Map<String, String>>): String {
        val hasBom = source.startsWith('\uFEFF')
        val original = source.removePrefix("\uFEFF").split(lineEnding)
        val lines = original.toMutableList()
        for ((section, settings) in sections) {
            val headers = lines.mapIndexedNotNull { index, line ->
                sectionHeader.matchEntire(line)?.groups?.get(1)?.let { index to it }
            }
            val matching = headers.withIndex().filter { (_, header) -> header.second.value.equals(section, true) }
            if (matching.isEmpty()) {
                if (lines.size == 1 && lines.single().isEmpty()) lines.clear()
                if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
                lines.add("[$section]")
                lines.addAll(settings.map { (key, value) -> "$key=$value" })
            }
            for ((position, header) in matching.asReversed()) {
                val (start, name) = header
                val end = headers.getOrNull(position + 1)?.first ?: lines.size
                lines[start] = lines[start].replaceRange(name.range, section)
                mergeSettings(lines, start + 1, end, settings)
            }
        }
        if (lines == original) return source
        if (lines.last().isNotEmpty()) lines.add("")
        val newline = lineEnding.find(source)?.value ?: "\n"
        return (if (hasBom) "\uFEFF" else "") + lines.joinToString(newline)
    }

    private fun mergeSettings(lines: MutableList<String>, start: Int, end: Int, settings: Map<String, String>) {
        val missing = settings.toMutableMap()
        val duplicates = mutableListOf<Int>()
        var insertAt = start
        for (index in start until end) {
            val line = lines[index]
            if (line.isNotBlank()) insertAt = index + 1
            val (indent, name, separator, current, suffix) = setting.matchEntire(line)?.destructured ?: continue
            val key = settings.keys.firstOrNull { it.equals(name, true) } ?: continue
            val expected = missing.remove(key)
            if (expected == null) {
                duplicates.add(index)
                continue
            }
            val matches = expected.toIntOrNull()?.let { current.toIntOrNull() == it } ?: current.equals(expected, true)
            lines[index] = indent + key + separator + (if (matches) current else expected) + suffix
        }
        lines.addAll(insertAt, missing.map { (key, value) -> "$key=$value" })
        for (index in duplicates.asReversed()) lines.removeAt(index)
    }
}
