package club.xiaojiawei.hs.app.utils

import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.ini4j.Ini

/**
 * 工作规则继承字段的配置迁移
 * @author 肖嘉威
 * @date 2026/11/9 20:14
 */
internal object WorkRuleMigration {
    fun migrate(config: Ini, defaults: String): Boolean {
        val section = config["time"] ?: config.add("time")
        if (section["WORK_TIME_RULE_VERSION"] == "2")
            return section.remove("WORK_TIME_RULE_HIGH_PRIORITY") != null
        val highPriority = section["WORK_TIME_RULE_HIGH_PRIORITY"].toBoolean()
        val mapper = jacksonObjectMapper()
        val savedRules = section["WORK_TIME_RULE_SET"]
        val sets = mapper.readTree(savedRules ?: defaults) as? ArrayNode
            ?: throw IllegalStateException("工作规则配置不是数组")
        for (set in sets) {
            for (value in set.path("timeRules")) {
                val rule = value as ObjectNode
                if (!highPriority) {
                    rule.putNull("runMode")
                    rule.putNull("strategyId")
                    rule.putNull("deckPos")
                } else if (savedRules == null) {
                    rule.put("runMode", "STANDARD")
                    rule.put("strategyId", "")
                    rule.putArray("deckPos").add(1)
                } else {
                    if (!rule.has("runMode")) rule.put("runMode", "STANDARD")
                    if (!rule.has("strategyId")) rule.put("strategyId", "")
                    if (!rule.has("deckPos")) rule.putArray("deckPos")
                }
            }
        }
        section.put("WORK_TIME_RULE_SET", mapper.writeValueAsString(sets))
        section.put("WORK_TIME_RULE_VERSION", "2")
        section.remove("WORK_TIME_RULE_HIGH_PRIORITY")
        return true
    }
}
