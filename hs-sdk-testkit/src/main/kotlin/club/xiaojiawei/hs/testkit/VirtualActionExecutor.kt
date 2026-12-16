package club.xiaojiawei.hs.testkit

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.runtime.ActionExecutor
import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.DispatchContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/**
 * 仅记录派发，不修改观测战场，也不生成虚构的确认。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class VirtualActionExecutor : ActionExecutor {
    private val actions = mutableListOf<RecordedAction>()

    @Synchronized
    override fun execute(context: DispatchContext): CompletionStage<ActionResult> {
        val reason = context.validateBeforeSend()
        if (reason.isPresent) return CompletableFuture.completedFuture(ActionResult(context.actionId(), ActionResult.StatusEnum.REJECTED, reason.get()))
        actions += RecordedAction(context.actionId(), context.action(), context.latestObservation().snapshot.version)
        return CompletableFuture.completedFuture(ActionResult(context.actionId(), ActionResult.StatusEnum.SENT, "Recorded by virtual executor"))
    }

    @Synchronized fun actions(): List<RecordedAction> = java.util.List.copyOf(actions)

    data class RecordedAction(val actionId: String, val action: GameAction, val observedVersion: StateVersion) {
        fun actionId() = actionId
        fun action() = action
        fun observedVersion() = observedVersion
    }
}
