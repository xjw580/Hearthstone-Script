package club.xiaojiawei.hs.app.injection

import club.xiaojiawei.hs.app.consts.ACSDK_TRACE_CONFIG_PATH
import club.xiaojiawei.hs.app.consts.ACSDK_TRACE_OUTPUT_PATH
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigUtil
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
    }

    private fun Boolean.toInt(): Int = if (this) 1 else 0
}
