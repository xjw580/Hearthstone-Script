package club.xiaojiawei.hs.testkit

import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.sdk.ActionFeedback
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.PluginContext
import club.xiaojiawei.hs.sdk.SessionEnd
import club.xiaojiawei.hs.sdk.SessionStart
import club.xiaojiawei.hs.sdk.StrategyFactory
import club.xiaojiawei.hs.sdk.StrategySession

/**
 * 全部状态与插件回调限定在运行器的串行工作线程中。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal class GameSessionStrategy(
    private val factory: StrategyFactory,
    private val pluginContext: PluginContext,
    private val onFailure: (Throwable) -> Unit = {}
) : StrategySession {
    private var currentGame: GameKey? = null
    private var currentSession: StrategySession? = null
    private var currentPlayerId = 0
    private var cleanupFailure: Throwable? = null
    private var closed = false

    override fun decide(context: DecisionContext): Decision = try {
        decideCurrent(context)
    } catch (failure: Throwable) {
        if (failure !is java.util.concurrent.CancellationException) onFailure(failure)
        throw failure
    }

    private fun decideCurrent(context: DecisionContext): Decision {
        check(!closed) { "Game session lifecycle is closed" }
        cleanupFailure?.let { throw it }
        context.cancellation.throwIfCancelled()
        val nextGame = GameKey.from(context.snapshot.version)
        val previousGame = currentGame
        if (nextGame != previousGame || context.playerId != currentPlayerId) {
            if (previousGame != null) {
                val reason = when {
                    nextGame.sessionId != previousGame.sessionId -> SessionEnd.ReasonEnum.OBSERVATION_REPLACED
                    nextGame.epoch != previousGame.epoch -> SessionEnd.ReasonEnum.STATE_REBUILT
                    else -> SessionEnd.ReasonEnum.IDENTITY_CHANGED
                }
                endAndCloseCurrentSession(SessionEnd(reason, context.snapshot))
            }
            context.cancellation.throwIfCancelled()
            val session = java.util.Objects.requireNonNull(factory.createSession(pluginContext), "Strategy factory returned null")
            currentSession = session
            currentGame = nextGame
            currentPlayerId = context.playerId
            try {
                session.onSessionStart(SessionStart(context.snapshot.version, context.playerId))
            } catch (failure: Throwable) {
                if (failure !is RuntimeException && failure !is Error) throw failure
                try { endAndCloseCurrentSession(SessionEnd(SessionEnd.ReasonEnum.CALLBACK_FAILED, context.snapshot)) }
                catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
                cleanupFailure = failure
                throw failure
            }
        }
        context.cancellation.throwIfCancelled()
        return requireNotNull(currentSession).decide(context)
    }

    /** decide 延迟创建真实单局会话，再向其发送独立的开始回调。 */
    override fun onSessionStart(start: SessionStart) = Unit

    override fun onActionFeedback(feedback: ActionFeedback) {
        if (currentGame == GameKey.from(feedback.sourceVersion())) currentSession?.onActionFeedback(feedback)
    }

    override fun onSessionEnd(end: SessionEnd) {
        val session = currentSession ?: return
        var actualEnd = end
        if (end.reason == SessionEnd.ReasonEnum.GAME_ENDED) {
            val endedGame = GameKey.from(requireNotNull(end.finalSnapshot()).version)
            val game = requireNotNull(currentGame)
            if (endedGame != game) {
                val reason = if (endedGame.sessionId == game.sessionId) SessionEnd.ReasonEnum.STATE_REBUILT else SessionEnd.ReasonEnum.OBSERVATION_REPLACED
                actualEnd = SessionEnd(reason, end.finalSnapshot())
            }
        }
        session.onSessionEnd(actualEnd)
    }

    override fun close() {
        if (closed) return
        closed = true
        cleanupFailure?.let(::rethrow)
        closeCurrentSession()
    }

    private fun closeCurrentSession() {
        val previous = currentSession
        currentSession = null
        currentGame = null
        if (previous == null) return
        try { previous.close() }
        catch (failure: Throwable) {
            if (failure is RuntimeException || failure is Error) cleanupFailure = failure
            throw failure
        }
    }

    /** 同时保留回调与资源清理错误，并且不复用已结束的委托。 */
    private fun endAndCloseCurrentSession(end: SessionEnd) {
        var failure: Throwable? = null
        try { onSessionEnd(end) }
        catch (error: Throwable) {
            if (error !is RuntimeException && error !is Error) throw error
            failure = error
        }
        try { closeCurrentSession() }
        catch (cleanup: Throwable) {
            if (cleanup !is RuntimeException && cleanup !is Error) throw cleanup
            if (failure == null) failure = cleanup else if (failure !== cleanup) failure.addSuppressed(cleanup)
        }
        failure?.let { cleanupFailure = it; rethrow(it) }
    }

    private fun rethrow(failure: Throwable): Nothing = when (failure) {
        is RuntimeException -> throw failure
        is Error -> throw failure
        else -> throw IllegalStateException(failure)
    }

    private data class GameKey(val sessionId: String, val epoch: Long) {
        companion object {
            fun from(version: StateVersion) = GameKey(version.sessionId, version.epoch)
        }
    }
}
