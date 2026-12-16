package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.ConfirmationOperationEnum
import club.xiaojiawei.hs.runtime.OperationDefaults
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.io.Reader

/**
 * 读写按操作保存的默认确认设置。
 * @author 肖嘉威
 * @date 2026/11/29 01:58
 */
object ActionConfirmationSettingsCodec {
    private val json = ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun read(operation: ConfirmationOperationEnum, reader: Reader): OperationDefaults {
        val document = json.readTree(reader)
        if (document == null || !document.isObject) throw IOException("动作确认配置须为 JSON 对象")
        val required = OperationDefaults(
            log = document.boolean("log"),
            visual = document.boolean("visual"),
            logTimeoutMillis = document.millis("logTimeoutMillis"),
        )
        val readiness = document.get("sourceReadiness")?.let { value ->
            InputReadinessPolicyEnum.entries.firstOrNull { it.name == value.textValue() }
                ?: throw IOException("来源就绪策略无效")
        } ?: required.sourceReadiness
        return normalize(
            operation,
            required.copy(
                sourceReadiness = readiness,
                checkTarget = document.boolean("checkTarget", required.checkTarget),
                checkIdentity = document.boolean("checkIdentity", required.checkIdentity),
                readinessTimeoutMillis = document.millis("readinessTimeoutMillis", required.readinessTimeoutMillis),
                targetTimeoutMillis = document.millis("targetTimeoutMillis", required.targetTimeoutMillis),
            ),
        )
    }

    fun write(operation: ConfirmationOperationEnum, settings: OperationDefaults): String {
        val value = normalize(operation, settings)
        val document = json.createObjectNode()
            .put("log", value.log)
            .put("visual", value.visual)
            .put("sourceReadiness", value.sourceReadiness.name)
            .put("checkTarget", value.checkTarget)
            .put("readinessTimeoutMillis", value.readinessTimeoutMillis)
            .put("targetTimeoutMillis", value.targetTimeoutMillis)
            .put("logTimeoutMillis", value.logTimeoutMillis)
            .put("checkIdentity", value.checkIdentity)
        return json.writerWithDefaultPrettyPrinter().writeValueAsString(document)
    }

    private fun normalize(operation: ConfirmationOperationEnum, settings: OperationDefaults): OperationDefaults {
        if (settings.logTimeoutMillis <= 0 || settings.readinessTimeoutMillis <= 0 || settings.targetTimeoutMillis <= 0)
            throw IOException("等待时间必须为正数")
        return settings.copy(
            log = settings.log && operation.supportsLog,
            visual = settings.visual && operation.supportsVisual,
            sourceReadiness = if (operation.supportsReadiness) settings.sourceReadiness else InputReadinessPolicyEnum.IGNORE,
            checkTarget = settings.checkTarget && operation.supportsTarget,
            checkIdentity = settings.checkIdentity && operation.supportsIdentity,
        )
    }

    private fun JsonNode.boolean(field: String, default: Boolean? = null): Boolean {
        val value = get(field) ?: return default ?: throw IOException("动作确认配置缺少字段：$field")
        if (!value.isBoolean) throw IOException("动作确认配置字段须为布尔值：$field")
        return value.booleanValue()
    }

    private fun JsonNode.millis(field: String, default: Long? = null): Long {
        val value = get(field) ?: return default ?: throw IOException("动作确认配置缺少字段：$field")
        if (!value.isIntegralNumber || !value.canConvertToLong()) throw IOException("动作确认配置字段须为整数：$field")
        return value.longValue()
    }
}
