package club.xiaojiawei.hs.template.strategy

/**
 * 示例策略配置。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal data class ExampleConfiguration(val enabled: Boolean, val maxKeepCost: Int) {
    fun enabled(): Boolean = enabled
    fun maxKeepCost(): Int = maxKeepCost

    companion object {
        fun parse(values: Map<String, String>): ExampleConfiguration {
            val enabled = values["enabled"]?.toBooleanStrict() ?: true
            val cost = values["mulligan.maxKeepCost"]?.toInt() ?: 2
            if (cost !in 0..20) throw IllegalArgumentException("起手保留最高费用应为 0–20")
            return ExampleConfiguration(enabled, cost)
        }
    }
}
