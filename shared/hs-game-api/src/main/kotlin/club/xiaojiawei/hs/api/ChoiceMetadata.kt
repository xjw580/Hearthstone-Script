package club.xiaojiawei.hs.api

/**
 * 保留选择协议字段。空值表示尚未观测，原始拼写、空文本和来源零值均保留。
 * 此处不解析实体、不推断展示布局，也不补齐任务列表。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ChoiceMetadata(
    rawType: String?,
    rawSource: String?,
    taskList: Int?,
    visibility: ChoiceVisibilityEnum?
) {
    /**
     * 协议中的原始选择类型；未观测时为 null。
     */
    val rawType: String? = rawType
    /**
     * 协议中的原始来源描述；未观测时为 null。
     */
    val rawSource: String? = rawSource
    /**
     * 关联的任务列表编号；未观测时为 null。
     */
    val taskList: Int? = taskList
    /**
     * 选择界面的观测展示状态。
     */
    val visibility: ChoiceVisibilityEnum = java.util.Objects.requireNonNull(visibility, "visibility")!!
    init {
        taskList?.let { ApiChecks.nonNegative(it, "taskList") }
    }
    /**
     * 根据原始类型解析的选择类别；无法识别时为 UNKNOWN。
     */
    val kind: ChoiceKindEnum
        get() = when (rawType) {
            "GENERAL" -> ChoiceKindEnum.GENERAL
            "MULLIGAN" -> ChoiceKindEnum.MULLIGAN
            else -> ChoiceKindEnum.UNKNOWN
        }

    override fun equals(other: Any?): Boolean = other is ChoiceMetadata &&
            java.util.Objects.equals(rawType, other.rawType) &&
            java.util.Objects.equals(rawSource, other.rawSource) &&
            java.util.Objects.equals(taskList, other.taskList) &&
            java.util.Objects.equals(visibility, other.visibility)
    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(rawType)
        result = 31 * result + java.util.Objects.hashCode(rawSource)
        result = 31 * result + java.util.Objects.hashCode(taskList)
        result = 31 * result + java.util.Objects.hashCode(visibility)
        return result
    }
    override fun toString(): String = "ChoiceMetadata[rawType=$rawType, rawSource=$rawSource, taskList=$taskList, visibility=$visibility]"
}
