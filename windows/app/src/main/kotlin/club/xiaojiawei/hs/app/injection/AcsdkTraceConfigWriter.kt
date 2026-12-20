package club.xiaojiawei.hs.app.injection

import club.xiaojiawei.hs.app.consts.*
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.InjectUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * ACSDK Hook 配置写入器
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
object AcsdkTraceConfigWriter {
    fun write() {
        Files.createDirectories(ACSDK_TRACE_CONFIG_PATH.parent)
        val content = buildString {
            appendLine("[acsdk]")
            appendLine("enabled=${ConfigUtil.getBoolean(ConfigEnum.PREVENT_AC).toInt()}")
            appendLine("dump=${ConfigUtil.getBoolean(ConfigEnum.ACSDK_DUMP).toInt()}")
            appendLine("output=${ACSDK_TRACE_OUTPUT_PATH.toAbsolutePath().normalize()}")
        }
        Files.writeString(ACSDK_TRACE_CONFIG_PATH, content, StandardCharsets.UTF_8)
        updateCachedConfig(content)
    }

    private fun updateCachedConfig(content: String) {
        val bn = SystemUtil.findDllFile(LIB_BN_FILE).getOrNull() ?: return
        val hook = SystemUtil.findDllFile(LIB_ACSDK_TRACE_HOOK_FILE).getOrNull() ?: return
        val injector = SystemUtil.findToolFile(INJECT_UTIL_FILE).getOrNull() ?: return
        val directory = InjectUtil.bundleDirectory(bn, listOf(hook, injector))
        if (Files.isDirectory(directory)) {
            Files.writeString(directory.resolve(ACSDK_TRACE_CONFIG_PATH.fileName), content, StandardCharsets.UTF_8)
        }
    }

    private fun Boolean.toInt(): Int = if (this) 1 else 0
}
