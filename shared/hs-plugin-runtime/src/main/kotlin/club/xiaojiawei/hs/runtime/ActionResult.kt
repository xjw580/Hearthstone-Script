package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.sdk.ConfirmationEvidence

/**
 * 动作输入执行及确认结果。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class ActionResult(
    /**
     * 动作唯一标识，用于关联提交、输入执行和后续确认。
     */
    val actionId: String,
    /**
     * 本次上报的执行或确认状态，不同状态的完成语义见 [StatusEnum]。
     */
    val status: StatusEnum,
    /**
     * 状态说明；拒绝、超时或结果未知时记录具体原因。
     */
    val detail: String,
    /**
     * 已取得的日志和视觉确认证据；未取得证据不等同于动作未执行。
     */
    val evidence: ConfirmationEvidence = ConfirmationEvidence(),
    /**
     * 已完成发送的目标点击数；null 表示未统计，不代表游戏已接受。
     */
    val submittedTargetCount: Int? = null,
    /**
     * 系统在投递输入时发现实际命中的窗口不属于预期目标。
     */
    val inputTargetMismatch: Boolean = false,
    /**
     * 输入发送前发现的战场布局问题，用于判断相同动作是否可以重试。
     */
    val boardRejection: ActionSlots.BoardRejection? = null,
) {
    /**
     * 动作生命周期状态；未知或超时不表示成功，也不表示可以安全重发原动作。
     */
    enum class StatusEnum {
        /**
         * 动作被校验或交互检查拒绝，结束本次执行；具体原因见 [ActionResult.detail]。
         */
        REJECTED,

        /**
         * 输入已发送，仍等待后续结果，不代表游戏已确认动作生效。
         */
        SENT,

        /**
         * 输入执行完成且未要求日志或视觉确认，不代表已取得游戏生效证据。
         */
        EXECUTED,

        /**
         * 动作已被接受并触发选项，释放输入通道处理选择；父动作仍等待后续确认。
         */
        ACCEPTED_AWAITING_CHOICE,

        /**
         * 本次动作要求的日志或视觉确认均已完成，实际证据见 [ActionResult.evidence]。
         */
        CONFIRMED,

        /**
         * 等待日志或视觉确认超过时限，无法据此判断动作是否已生效。
         */
        TIMED_OUT,

        /**
         * 无法确定动作的最终执行结果，可能已经发送输入或取得部分确认证据。
         */
        UNKNOWN
    }

    /**
     * 返回动作标识，供方法式调用方使用。
     */
    fun actionId() = actionId
    /**
     * 返回本次上报的状态。
     */
    fun status() = status
    /**
     * 返回状态说明或失败原因。
     */
    fun detail() = detail
}
