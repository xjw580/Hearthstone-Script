package club.xiaojiawei.hs.builtin.util

import kotlin.collections.iterator

/**
 * 按完整卡牌编号索引的不可变偏好，不解释无关插件字段。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class BuiltinPreferences private constructor(priorities: Map<String, Double>, keepCosts: Map<String, Int>) {
    private val priorities: Map<String, Double> = priorities.toMap()
    private val keepCosts: Map<String, Int> = keepCosts.toMap()

    fun playPriority(cardId: String?): Double = if (cardId == null) 0.0 else priorities[cardId] ?: 0.0

    fun mulliganKeepCost(cardId: String?, defaultCost: Int): Int {
        require(defaultCost in 0..20) { "Default keep cost must be between 0 and 20" }
        return if (cardId == null) defaultCost else keepCosts[cardId] ?: defaultCost
    }

    companion object {
        const val BATTLEGROUNDS_SIMULATION_KEY = "battlegrounds.simulation"

        private const val PREFIX = "card."
        private const val PLAY = ".playPriority"
        private const val MULLIGAN = ".mulliganKeepCost"
        private val EXACT_ID = Regex("[A-Za-z0-9_]+")

        fun battlegroundsSimulationEnabled(config: Map<String, String>): Boolean =
            config[BATTLEGROUNDS_SIMULATION_KEY]?.toBooleanStrictOrNull() ?: true

        /**
         * 校验搜索和单卡偏好配置。
         */
        fun validate(config: Map<String, String>) {
            validateSearchSettings(config)
            from(config)
        }

        /**
         * 校验蒙特卡洛搜索及默认起手费用字段。
         */
        fun validateSearchSettings(config: Map<String, String>) {
            SearchSettings.parse(config)
        }

        /**
         * 返回设置页可用于填充搜索和起手字段的默认配置。
         */
        fun searchDefaults(): Map<String, String> = SearchSettings.defaults.toMap()

        fun from(config: Map<String, String>): BuiltinPreferences {
            val priorities = linkedMapOf<String, Double>()
            val keepCosts = linkedMapOf<String, Int>()
            for ((key, raw) in config) {
                if (!key.startsWith(PREFIX)) continue
                val suffix = when {
                    key.endsWith(PLAY) -> PLAY
                    key.endsWith(MULLIGAN) -> MULLIGAN
                    else -> continue
                }
                require(key.length > PREFIX.length + suffix.length) { "$key is missing an exact card id" }
                val cardId = key.substring(PREFIX.length, key.length - suffix.length)
                require(EXACT_ID.matches(cardId)) { "$key must use an exact card id containing only letters, digits and underscores" }
                requireNotNull(raw) { "$key requires a numeric value" }
                try {
                    if (suffix == PLAY) {
                        val value = raw.toDouble()
                        require(value.isFinite() && value in -10000.0..10000.0) { "$key must be finite and between -10000 and 10000" }
                        priorities[cardId] = value
                    } else {
                        val value = raw.toInt()
                        require(value in 0..20) { "$key must be between 0 and 20" }
                        keepCosts[cardId] = value
                    }
                } catch (invalid: NumberFormatException) {
                    throw IllegalArgumentException("$key is not a valid number", invalid)
                }
            }
            return BuiltinPreferences(priorities, keepCosts)
        }
    }
}
