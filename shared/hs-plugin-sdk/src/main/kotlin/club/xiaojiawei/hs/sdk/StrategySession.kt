package club.xiaojiawei.hs.sdk


/**
 * 单个可替换策略实例的状态。回调在日志写入线程之外串行执行。
 * 耗时回调须配合取消；返回的决策仅是交由宿主处理的意图。
 * @author 肖嘉威
 * @date 2026/10/24
 */
fun interface StrategySession : AutoCloseable {
    /**
     * 首次 decide 之前调用；未使用实例可能在未收到此回调时关闭。
     */
    fun onSessionStart(context: SessionStart) {}

    /**
     * 根据本次请求的固定观测返回一个动作或等待结果，不直接操作游戏。
     * 耗时循环应检查 [DecisionContext.cancellation]；动作提交后由宿主验证并执行。
     */
    fun decide(context: DecisionContext): Decision

    /**
     * 在后续排队决策前串行反馈。SENT 不等于 CONFIRMED。
     * 反馈不会转移给替换实例，关闭开始后不再接收新反馈。
     * 已接收回调在 onSessionEnd 前处理完成，宿主继续持有未完成动作。
     */
    fun onActionFeedback(feedback: ActionFeedback) {}

    /**
     * close 前的最后一次回调；即使此回调失败，宿主也会执行关闭。
     */
    fun onSessionEnd(context: SessionEnd) {}

    /**
     * 释放本实例持有的资源。实例可能在未开始使用时被关闭，关闭不代表对局结束。
     */
    override fun close() {}
}
