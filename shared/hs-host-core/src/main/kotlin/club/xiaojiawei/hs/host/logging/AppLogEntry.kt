package club.xiaojiawei.hs.host.logging

import java.time.Instant

/**
 * 应用日志的来源分类
 * @author 肖嘉威
 * @date 2026/11/27 23:51
 */
enum class AppLogCategoryEnum {
    APPLICATION,
    ACTION,
    PLUGIN,
}

/**
 * 日志条目的级别
 * @author 肖嘉威
 * @date 2026/11/27 23:51
 */
enum class AppLogLevelEnum {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

val DEFAULT_FILE_LOG_LEVEL = AppLogLevelEnum.INFO

/**
 * 日志界面中的一条记录
 * @author 肖嘉威
 * @date 2026/11/27 23:51
 */
data class AppLogEntry(
    val id: Long,
    val time: Instant,
    val category: AppLogCategoryEnum,
    val level: AppLogLevelEnum,
    val message: String,
    val caller: StackTraceElement? = null,
)

/**
 * 日志界面的分类和级别选择
 * @author 肖嘉威
 * @date 2026/11/27 23:51
 */
data class AppLogFilter(
    val categories: Set<AppLogCategoryEnum> = AppLogCategoryEnum.entries.toSet(),
    val levels: Set<AppLogLevelEnum> = setOf(AppLogLevelEnum.INFO, AppLogLevelEnum.WARN, AppLogLevelEnum.ERROR),
) {
    fun matches(category: AppLogCategoryEnum, level: AppLogLevelEnum): Boolean =
        category in categories && level in levels
}
