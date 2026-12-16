package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.builtin.util.SearchSettingEnum.*
import club.xiaojiawei.hs.simulation.search.SearchBudget

/**
 * 仅校验已识别的搜索设置，其余插件配置留给其他策略解释。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal data class SearchSettings(val budget: SearchBudget, val maxMillis: Int, val workLimit: Int, val seed: Long) {
    fun budget() = budget
    fun maxMillis() = maxMillis
    fun workLimit() = workLimit
    fun seed() = seed

    companion object {
        val defaults = SearchSettingEnum.entries.associate { it.key to it.defaultValue }

        fun parse(config: Map<String, String>): SearchSettings {
            integer(config, MULLIGAN_MAX_KEEP_COST)
            val iterations = integer(config, ITERATIONS)
            val depth = integer(config, DEPTH)
            val nodes = integer(config, NODES)
            val millis = integer(config, MAX_MILLIS)
            val work = integer(config, WORK_LIMIT)
            val seed = try {
                (config[SEED.key] ?: SEED.defaultValue).toLong()
            } catch (failure: NumberFormatException) {
                throw IllegalArgumentException("search.seed must be a signed 64-bit integer", failure)
            }
            return SearchSettings(SearchBudget(iterations, depth, nodes), millis, work, seed)
        }

        private fun integer(config: Map<String, String>, setting: SearchSettingEnum): Int {
            val key = setting.key
            val value = try {
                (config[key] ?: setting.defaultValue).toInt()
            } catch (failure: NumberFormatException) {
                throw IllegalArgumentException("$key must be an integer", failure)
            }
            require(value.toLong() in setting.range) {
                "$key must be between ${setting.range.first} and ${setting.range.last}"
            }
            return value
        }
    }
}
