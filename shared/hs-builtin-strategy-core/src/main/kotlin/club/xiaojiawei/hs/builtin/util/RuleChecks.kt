package club.xiaojiawei.hs.builtin.util

/**
 * 起手与发现策略对不支持的选择上下文给出具体原因。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal object RuleChecks {
    fun require(condition: Boolean, reason: String) { if (!condition) throw Unsupported(reason) }
    class Unsupported(message: String) : RuntimeException(message)
}
