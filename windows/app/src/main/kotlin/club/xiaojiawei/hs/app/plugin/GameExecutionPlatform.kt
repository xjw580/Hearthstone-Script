package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.MulliganInput
import club.xiaojiawei.hs.automation.TurnReadiness
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.runtime.ActionExecutor
import club.xiaojiawei.hs.runtime.ActionConfirmationState
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.sdk.InteractionKindEnum
import java.time.Duration
import java.util.concurrent.CompletionStage

/**
 * 策略执行编排使用的输入与视觉观察端口。
 * @author 肖嘉威
 * @date 2026/11/7 13:55
 */
interface GameExecutionPlatform : AutoCloseable {
    fun inputReady(): Boolean = true
    fun presentationDelay(snapshot: GameSnapshot): Duration
    fun update(snapshot: GameSnapshot, playerId: Int?)
    fun watch(entityId: Int, kind: InteractionKindEnum): AutoCloseable
    fun readySource(request: TurnReadiness.Request): String?
    fun stopTurnObservation()

    /**
     * prepareInput 获取输入许可并返回已准备的结果视觉确认，beforeInput 在首次实际输入前登记日志确认起点。
     */
    fun createExecutor(
        prepareInput: (DispatchContext) -> VisualConfirmation?,
        beforeInput: (DispatchContext) -> Unit,
        inputSent: (DispatchContext, Int?) -> Unit,
        inputFailed: (DispatchContext) -> Unit,
        whileEndTurnPending: (DispatchContext, (ActionConfirmationState) -> Unit) -> Boolean,
    ): Executor

    /**
     * 停止视觉观察；输入执行器由编排层单独排空和关闭。
     */
    override fun close()

    /**
     * 执行器由编排层在输入排空后关闭。
     */
    interface Executor : ActionExecutor, AutoCloseable {
        val mulliganInput: MulliganInput

        fun invalidateSelection() = Unit

        /**
         * 等待已排队输入实际退出，包含取消信号发出后仍未返回的调用。
         */
        fun awaitIdle(): CompletionStage<Void>
    }
}
