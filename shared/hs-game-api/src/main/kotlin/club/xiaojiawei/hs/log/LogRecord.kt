package club.xiaojiawei.hs.log

/**
 * 读取器提供的完整日志行，序列号在来源会话内单调递增。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class LogRecord(val source: String, val sequence: Long, val rawLine: String) {
    init {
        require(source.isNotBlank() && sequence >= 0) { "source must be nonblank and sequence must be nonnegative" }
        require('\n' !in rawLine && '\r' !in rawLine) { "a LogRecord contains one complete line without its terminator" }
    }
    fun source() = source
    fun sequence() = sequence
    fun rawLine() = rawLine
}
