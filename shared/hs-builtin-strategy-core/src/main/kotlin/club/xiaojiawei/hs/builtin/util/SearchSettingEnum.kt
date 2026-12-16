package club.xiaojiawei.hs.builtin.util

/**
 * 内置搜索可编辑的设置项及默认值。
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
enum class SearchSettingEnum(val key: String, val defaultValue: String, val range: LongRange) {
    ITERATIONS("search.iterations", "1200", 1L..50_000L),
    DEPTH("search.depth", "6", 1L..24L),
    NODES("search.nodes", "4096", 2L..50_000L),
    MAX_MILLIS("search.maxMillis", "250", 1L..5000L),
    WORK_LIMIT("search.workLimit", "8192", 1L..100_000L),
    SEED("search.seed", "0", Long.MIN_VALUE..Long.MAX_VALUE),
    MULLIGAN_MAX_KEEP_COST("mulligan.maxKeepCost", "2", 0L..20L),
}
