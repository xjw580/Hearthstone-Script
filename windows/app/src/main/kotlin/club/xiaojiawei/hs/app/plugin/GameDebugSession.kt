package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.runtime.ActionValidator
import club.xiaojiawei.hs.runtime.Observation
import club.xiaojiawei.hs.runtime.GameStrategyCoordinator
import club.xiaojiawei.hs.sdk.*
import java.util.concurrent.CompletionStage

/**
 * 将实时对局中的手动动作交给宿主执行并保存反馈。
 * @author 肖嘉威
 * @date 2026/11/8 00:17
 */
class GameDebugSession(createBridge: (StrategyFactory) -> GameExecutionBridge) {
    internal companion object {
        const val FACTORY_ID = "game-debug"
    }

    private var command: Decision.Action? = null
    private var frame: GameLogSession.Frame? = null
    private var playerId: Int? = null
    private var closed = false
    private var closeResult: CompletionStage<Void>? = null
    private val records = mutableListOf<ActionFeedback>()
    private var message = "等待手动动作"
    private val bridge = createBridge(object : StrategyFactory {
        override fun id() = FACTORY_ID

        override fun createSession(context: PluginContext) = object : StrategySession {
            override fun decide(context: DecisionContext): Decision = synchronized(this@GameDebugSession) {
                val next = command ?: return@synchronized Decision.Wait("等待手动动作")
                command = null
                val reason = rejection(next, context.snapshot, context.playerId)
                if (closed || reason != null) {
                    message = reason ?: "调试会话已结束"
                    Decision.Wait(message)
                } else next
            }

            override fun onActionFeedback(feedback: ActionFeedback) = synchronized(this@GameDebugSession) {
                records += feedback
                if (records.size > 200) records.removeAt(0)
                Unit
            }
        }
    })

    val isClosed: Boolean get() = synchronized(this) { closed }
    val feedback: List<ActionFeedback> get() = synchronized(this) { records.toList() }
    val detail: String get() = synchronized(this) {
        bridge.status.failure?.message ?: if (busy) bridge.detail else message
    }
    val busy: Boolean get() = synchronized(this) {
        command != null || bridge.status.phase in setOf(
            GameStrategyCoordinator.PhaseEnum.STARTING, GameStrategyCoordinator.PhaseEnum.DECIDING,
            GameStrategyCoordinator.PhaseEnum.DISPATCHING, GameStrategyCoordinator.PhaseEnum.AWAITING_RESOLUTION,
            GameStrategyCoordinator.PhaseEnum.STOPPING,
        )
    }
    val ready: Boolean get() = synchronized(this) {
        !closed && !busy && playerId != null && frame?.decisionReady == true &&
                bridge.status.phase == GameStrategyCoordinator.PhaseEnum.WAITING_FOR_CHANGE
    }

    fun start() = bridge.start()

    @Synchronized
    fun observe(incoming: GameLogSession.Frame, identity: LocalPlayerResolver.Resolution) {
        if (closed) return
        command?.let { rejection(it, incoming.snapshot, identity.playerId) }?.let {
            command = null
            message = it
        }
        frame = incoming
        playerId = identity.playerId
        bridge.observe(incoming, identity)
    }

    /**
     * 返回拒绝原因；null 表示已接收，执行结果由 feedback 提供。
     */
    @Synchronized
    fun submit(decision: Decision.Action): String? {
        if (!ready) return "调试会话尚未就绪或仍有动作执行中"
        val current = checkNotNull(frame)
        val player = checkNotNull(playerId)
        val selected = if (decision.basedOn != null) decision else decision.copy(
            basedOn = Observation(current.snapshot, current.decisionReady, current.history).forPlayer(player)
        )
        rejection(selected, current.snapshot, player)?.let { return it }
        command = selected
        message = "等待手动动作"
        bridge.requestDecision()
        return null
    }

    private fun rejection(decision: Decision.Action, current: GameSnapshot, player: Int?): String? {
        val source = checkNotNull(decision.basedOn)
        if (source.playerId != player) return "动作观测属于其他玩家"
        return ActionValidator.sourceRejection(source.snapshot, current, player, decision.strictMode)
    }

    @Synchronized
    fun closeAsync(): CompletionStage<Void> {
        closeResult?.let { return it }
        closed = true
        command = null
        message = "调试已结束"
        return bridge.closeAsync().also { closeResult = it }
    }
}
