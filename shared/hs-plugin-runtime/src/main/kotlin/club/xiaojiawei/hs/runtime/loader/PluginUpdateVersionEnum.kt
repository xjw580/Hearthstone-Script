package club.xiaojiawei.hs.runtime.loader

/**
 * 插件更新时导入版本与已安装版本的关系。
 * @author 肖嘉威
 * @date 2026/11/29 23:59
 */
enum class PluginUpdateVersionEnum {
    HIGHER, EQUAL, LOWER, UNKNOWN;

    companion object {
        private val numericVersion = Regex("[0-9]+(?:\\.[0-9]+)*")

        fun compare(incoming: String, installed: String?): PluginUpdateVersionEnum {
            if (incoming == installed) return EQUAL
            if (installed == null || !numericVersion.matches(incoming) || !numericVersion.matches(installed)) {
                return UNKNOWN
            }
            val incomingParts = incoming.split('.')
            val installedParts = installed.split('.')
            for (i in 0 until maxOf(incomingParts.size, installedParts.size)) {
                val left = incomingParts.getOrNull(i).orEmpty().trimStart('0')
                val right = installedParts.getOrNull(i).orEmpty().trimStart('0')
                val order = compareValuesBy(left, right, String::length, { it })
                if (order != 0) return if (order > 0) HIGHER else LOWER
            }
            return EQUAL
        }
    }
}
