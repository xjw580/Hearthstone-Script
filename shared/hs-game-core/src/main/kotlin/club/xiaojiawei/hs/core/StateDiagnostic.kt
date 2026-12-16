package club.xiaojiawei.hs.core

/**
 * 状态重建诊断，与协议语法诊断分别报告。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class StateDiagnostic(val code: String, val message: String) {
    fun code() = code
    fun message() = message
}

/**
 * Power 日志读取器报告的来源诊断。
 */
interface PowerLogSourceDiagnostic {
    val code: String
    val message: String
}
