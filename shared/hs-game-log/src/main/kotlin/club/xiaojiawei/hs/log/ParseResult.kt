package club.xiaojiawei.hs.log

/**
 * 一次增量解析产生的不可变事件及诊断。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ParseResult(events: List<ProtocolEvent>, diagnostics: List<ParseDiagnostic>) {
    val events: List<ProtocolEvent> = java.util.List.copyOf(events)
    val diagnostics: List<ParseDiagnostic> = java.util.List.copyOf(diagnostics)
    fun events() = events
    fun diagnostics() = diagnostics
    override fun equals(other: Any?) = other is ParseResult && events == other.events && diagnostics == other.diagnostics
    override fun hashCode() = java.util.Objects.hash(events, diagnostics)
    override fun toString() = "ParseResult(events=$events, diagnostics=$diagnostics)"
    companion object {
        fun empty() = ParseResult(emptyList(), emptyList())
    }
}
