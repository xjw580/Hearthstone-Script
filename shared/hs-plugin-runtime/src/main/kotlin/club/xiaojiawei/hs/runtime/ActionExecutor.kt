/**
 * @author 肖嘉威
 * @date 2026/10/24
 */
package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.core.ActionLogTracker
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import java.time.Duration
import java.util.concurrent.CompletionStage

/**
 * 宿主拥有的输入输出边界，执行器必须及时返回。
 * 排队或等待界面后，实际发送输入前必须调用 [DispatchContext.validateBeforeSend]。
 * 确认未发送时才返回 REJECTED，收到关联反馈后才返回 CONFIRMED；无法判断交付结果时返回 UNKNOWN。
 */
fun interface ActionExecutor {
    fun execute(context: DispatchContext): CompletionStage<ActionResult>

    /**
     * 准备派发后的独立执行时限。换牌等待当前请求确认或取消，返回空表示由请求生命周期控制。
     */
    fun executionTimeout(context: DecisionContext, action: Decision.Action): Duration? =
        when (action.action) {
            is GameAction.Mulligan -> null
            is GameAction.EndTurn, is GameAction.SendEmote, is GameAction.Concede,
            is GameAction.Choose, is GameAction.SelectHero -> Duration.ofSeconds(10)

            else -> Duration.ofSeconds(10).plus(ActionLogTracker.MAX_SETTLEMENT)
        }

    /**
     * 执行期限到达时提供已知的拒绝或未知结果；返回空时将本次动作记为超时。
     * 此回调不得等待或发送输入，不能将未确认的动作报告为成功。
     */
    fun timeoutResult(context: DispatchContext): ActionResult? = null
}
