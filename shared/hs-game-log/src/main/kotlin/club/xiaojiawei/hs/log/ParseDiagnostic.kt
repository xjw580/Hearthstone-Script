package club.xiaojiawei.hs.log

/**
 * 向宿主报告格式错误或不支持的日志，诊断本身不构成游戏事件。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class ParseDiagnostic(val record: LogRecord?, val severity: SeverityEnum, val code: String, val message: String) {
    enum class SeverityEnum { WARNING, ERROR }
    fun record() = record
    fun severity() = severity
    fun code() = code
    fun message() = message
}
