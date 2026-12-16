package club.xiaojiawei.hs.compatibility

import java.nio.file.Path

/**
 * SDK 静态接口兼容性检查结果
 * @author 肖嘉威
 * @date 2026/11/5 21:21
 */
data class CompatibilityReport(val problems: List<CompatibilityProblem>) {
    val status: CompatibilityStatusEnum
        get() = when {
            problems.any { it.incomplete } -> CompatibilityStatusEnum.INCOMPLETE
            problems.isNotEmpty() -> CompatibilityStatusEnum.INCOMPATIBLE
            else -> CompatibilityStatusEnum.COMPATIBLE
        }
}

enum class CompatibilityStatusEnum { COMPATIBLE, INCOMPATIBLE, INCOMPLETE }

enum class ProblemKindEnum {
    INPUT_ERROR, DUPLICATE_CLASS, MISSING_DEPENDENCY, INVALID_HIERARCHY,
    MISSING_CLASS, MISSING_METHOD, MISSING_FIELD, INACCESSIBLE, STATIC_MISMATCH,
    TYPE_MISMATCH, ABSTRACT_METHOD, DEFAULT_METHOD_CONFLICT, FINAL_TYPE, FINAL_METHOD, FINAL_FIELD,
}

/**
 * source 为发生引用的类或成员，target 为无法满足的 JVM 符号。
 */
data class CompatibilityProblem(
    val kind: ProblemKindEnum,
    val archive: Path?,
    val source: String,
    val target: String,
    val message: String,
    val incomplete: Boolean = false,
)
