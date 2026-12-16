package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.StateVersion

/**
 * 宿主对原动作意图的结果反馈。SENT 不表示已被游戏接受。
 * EXECUTED 表示未要求确认且输入已经完成；CONFIRMED 表示所要求的确认均已完成。
 * ACCEPTED_AWAITING_CHOICE 表示已接受并等待选择，后续仍可收到父动作的最终确认结果。
 * EXECUTED、CONFIRMED、REJECTED、UNKNOWN 和 TIMED_OUT 均结束本次动作。未知或超时不表示成功，
 * 不重发原动作；宿主将非成功终态作为决策事件，反馈回调完成后可在同版本观测上重新决策。
 * observationVersion 可以缺失。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ActionFeedback constructor(
    decisionId: DecisionId?,
    actionId: ActionId?,
    action: GameAction?,
    sourceVersion: StateVersion?,
    observationVersion: StateVersion?,
    status: StatusEnum?,
    detail: String?,
    /**
     * 宿主用于确认动作结果的证据。
     */
    val evidence: ConfirmationEvidence = ConfirmationEvidence(),
    /**
     * 已完成发送的目标点击数；null 表示未统计，不代表游戏已接受。
     */
    val submittedTargetCount: Int? = null,
) {
    /**
     * 产生此动作的决策请求 ID。
     */
    val decisionId: DecisionId = SdkChecks.nonBlank(decisionId, "decisionId")
    /**
     * 宿主分配的动作 ID，用于关联同一动作的多次反馈。
     */
    val actionId: ActionId = SdkChecks.nonBlank(actionId, "actionId")
    /**
     * 本次反馈对应的原始动作意图。
     */
    val action: GameAction = java.util.Objects.requireNonNull(action, "action")!!
    /**
     * 作出动作决策时依据的状态版本。
     */
    val sourceVersion: StateVersion = java.util.Objects.requireNonNull(sourceVersion, "sourceVersion")!!
    /**
     * 反馈时可用的观测版本；未取得观测时为 null。
     */
    val observationVersion: StateVersion? = observationVersion
    /**
     * 动作当前的处理结果；SENT 不表示成功。
     */
    val status: StatusEnum = java.util.Objects.requireNonNull(status, "status")!!
    /**
     * 宿主提供的结果说明或失败原因。
     */
    val detail: String = java.util.Objects.requireNonNull(detail, "detail")!!

    /**
     * 动作处理与确认的状态。
     */
    enum class StatusEnum { SENT, EXECUTED, ACCEPTED_AWAITING_CHOICE, CONFIRMED, REJECTED, UNKNOWN, TIMED_OUT }

    /**
     * 产生此动作的决策请求 ID。
     */
    fun decisionId(): DecisionId = decisionId

    /**
     * 宿主分配的动作 ID，用于关联同一动作的多次反馈。
     */
    fun actionId(): ActionId = actionId

    /**
     * 本次反馈对应的原始动作意图。
     */
    fun action(): GameAction = action

    /**
     * 作出动作决策时依据的状态版本。
     */
    fun sourceVersion(): StateVersion = sourceVersion

    /**
     * 反馈时可用的观测版本；未取得观测时为 null。
     */
    fun observationVersion(): StateVersion? = observationVersion

    /**
     * 动作当前的处理结果；SENT 不表示成功，最终结果含义见 StatusEnum。
     */
    fun status(): StatusEnum = status

    /**
     * 宿主提供的结果说明或失败原因。
     */
    fun detail(): String = detail

    override fun equals(other: Any?): Boolean = other is ActionFeedback &&
            java.util.Objects.equals(decisionId, other.decisionId) &&
            java.util.Objects.equals(actionId, other.actionId) &&
            java.util.Objects.equals(action, other.action) &&
            java.util.Objects.equals(sourceVersion, other.sourceVersion) &&
            java.util.Objects.equals(observationVersion, other.observationVersion) &&
            java.util.Objects.equals(status, other.status) &&
            java.util.Objects.equals(detail, other.detail) && evidence == other.evidence &&
            submittedTargetCount == other.submittedTargetCount

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(decisionId)
        result = 31 * result + java.util.Objects.hashCode(actionId)
        result = 31 * result + java.util.Objects.hashCode(action)
        result = 31 * result + java.util.Objects.hashCode(sourceVersion)
        result = 31 * result + java.util.Objects.hashCode(observationVersion)
        result = 31 * result + java.util.Objects.hashCode(status)
        result = 31 * result + java.util.Objects.hashCode(detail)
        result = 31 * result + evidence.hashCode()
        result = 31 * result + java.util.Objects.hashCode(submittedTargetCount)
        return result
    }

    override fun toString(): String =
        "ActionFeedback[decisionId=$decisionId, actionId=$actionId, action=$action, sourceVersion=$sourceVersion, observationVersion=$observationVersion, status=$status, detail=$detail, evidence=$evidence, submittedTargetCount=$submittedTargetCount]"
}
