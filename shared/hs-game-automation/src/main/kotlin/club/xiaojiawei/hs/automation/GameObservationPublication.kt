package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.ChoiceKindEnum
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.core.ObservedGameTracker.GameKey
import club.xiaojiawei.hs.runtime.ActionExecutor
import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.runtime.InteractionObserver
import club.xiaojiawei.hs.runtime.InteractionWatch
import club.xiaojiawei.hs.runtime.Observation
import club.xiaojiawei.hs.runtime.hasEnded
import club.xiaojiawei.hs.sdk.InteractionKindEnum
import club.xiaojiawei.hs.sdk.VisualObservation
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.io.IOException
import java.util.concurrent.CompletionStage
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * 组合策略使用的日志、画面和回合计时。
 * @author 肖嘉威
 * @date 2026/11/28 23:01
 */
class GameObservationPublication {
    data class Readiness(
        val observationPlayerId: Int?,
        val decisionPlayerId: Int?,
        val decisionReady: Boolean,
        val mulliganWaitReason: String? = null,
    )

    private val turnTime = TurnTimeTracker()
    private val remainingTurnTime = turnTime::remaining
    private var visualRevision = 0L

    private class MulliganWait(val game: GameKey, val player: Int, val choice: Int) {
        val started = TimeSource.Monotonic.markNow()
        var reported = false
    }

    private var mulliganWait: MulliganWait? = null
    private var visual = VisualObservation.unavailable("尚未请求视觉观察")

    fun observeVisual(next: VisualObservation, revision: Long): Boolean {
        if (revision < visualRevision) return false
        visual = next
        visualRevision = revision
        return true
    }

    fun observeLog(
        frame: GameLogSession.Frame,
        readiness: Readiness,
        caughtUp: Boolean,
        updateVisual: (GameSnapshot, Int?) -> Unit,
    ) {
        turnTime.observe(frame, readiness.decisionPlayerId, caughtUp)
        updateVisual(frame.snapshot, readiness.decisionPlayerId)
    }

    fun observation(
        frame: GameLogSession.Frame,
        ready: Boolean,
        player: Int?,
        mulligan: MulliganInput,
        readiness: Readiness? = null,
    ): Observation {
        val state = frame.snapshot
        val confirmed = mulligan.isConfirmed(state, player)
        val decisionReady = ready && !confirmed
        if (readiness != null) checkMulliganWait(state, readiness, ready, confirmed)
        return Observation(
            state,
            decisionReady,
            frame.history,
            visual,
            visualRevision,
            remainingTurnTime = remainingTurnTime
        )
    }

    private fun checkMulliganWait(state: GameSnapshot, readiness: Readiness, ready: Boolean, confirmed: Boolean) {
        val player = readiness.observationPlayerId
        val offer = if (!ready && !confirmed && player != null && state.step.contains("MULLIGAN")) {
            state.choices.values.firstOrNull {
                it.playerId == player && it.kind == ChoiceKindEnum.MULLIGAN && it.status == ChoiceStatusEnum.OFFERED
            }
        } else null
        if (offer == null) {
            mulliganWait = null
            return
        }
        val game = GameKey.of(state.version)
        val wait = mulliganWait
        if (wait == null || wait.game != game || wait.player != offer.playerId || wait.choice != offer.id) {
            mulliganWait = MulliganWait(game, offer.playerId, offer.id)
            return
        }
        if (wait.reported || wait.started.elapsedNow() < 5.seconds) return
        wait.reported = true
        val reason = if (readiness.decisionReady) "候选画面未就绪" else readiness.mulliganWaitReason
        log.warn(actionLog, "换牌等待超过5秒，choiceId={}，原因={}", offer.id, reason)
    }

    fun clear() {
        mulliganWait = null
        turnTime.clear()
        clearVisual()
    }

    fun clearVisual() {
        visual = VisualObservation.unavailable("策略观测尚未就绪")
    }

    companion object {
        private val log = LoggerFactory.getLogger(GameObservationPublication::class.java)
        private val actionLog = MarkerFactory.getMarker("ACTION")

        fun retainsConcede(action: GameAction?, origin: StateVersion?, current: StateVersion): Boolean =
            action is GameAction.Concede && origin != null && origin.sessionId == current.sessionId && origin.epoch == current.epoch

        fun observationPlayer(version: StateVersion, identity: LocalPlayerResolver.Resolution): Int? =
            identity.observationPlayerId.takeIf { !identity.spectating && identity.version == version }

        /**
         * 日志追平时保留已验证的会话归属。新决策还需要可操作身份、宿主许可和当前画面就绪。
         */
        fun readiness(
            frame: GameLogSession.Frame,
            identity: LocalPlayerResolver.Resolution,
            caughtUp: Boolean,
            observationAvailable: Boolean,
            inputAllowed: Boolean,
            presentationReady: Boolean = true,
            playerFinished: Boolean = identity.hasEnded(frame.snapshot),
            retainFinishedPlayer: Boolean = false,
        ): Readiness {
            val status = frame.snapshot.syncStatus
            val ended = status == SyncStatusEnum.ENDED
            val inSync = status == SyncStatusEnum.SYNCHRONIZED
            val observationPlayerId = observationPlayer(frame.snapshot.version, identity).takeIf {
                observationAvailable && (inSync || ended) && (!playerFinished || ended || retainFinishedPlayer)
            }
            val decisionPlayerId = identity.playerId?.takeIf {
                it == observationPlayerId && caughtUp && inSync && !playerFinished
            }
            val ready = decisionPlayerId != null && frame.decisionReady && inputAllowed && presentationReady
            val reason = if (!ready && frame.snapshot.step.contains("MULLIGAN")) buildList {
                if (!observationAvailable) add("观测不可用")
                if (!inSync) add("对局未同步")
                if (playerFinished) add("本方已结束对局")
                if (!caughtUp) add("日志未追平")
                if (identity.playerId == null || identity.playerId != observationPlayerId)
                    add("无可操作身份(${identity.reason})")
                if (!frame.decisionReady) add(frame.mulliganWaitReason ?: "日志帧未就绪")
                if (!inputAllowed) add("宿主未允许输入")
                if (!presentationReady) add("展示等待未结束")
            }.joinToString("、") else null
            return Readiness(observationPlayerId, decisionPlayerId, ready, reason)
        }

        /**
         * 确认结果只能属于仍在使用的对局会话。等候抉择的已发送动作可以跨过原决策的取消。
         */
        fun isCurrentAction(context: DispatchContext, suspendedForChoice: Boolean = false): Boolean =
            currentActionObservation(context, suspendedForChoice) != null

        private fun currentActionObservation(context: DispatchContext, suspendedForChoice: Boolean = false): Observation? {
            if (!suspendedForChoice && context.decisionContext().cancellation.isCancelled()) return null
            val current = context.latestObservation()
            val origin = context.sourceObservation.snapshot.version
            val latest = current.snapshot.version
            return current.takeIf { it.scopeActive && origin.sessionId == latest.sessionId && origin.epoch == latest.epoch }
        }

        /**
         * 将仍属当前工作轮次的动作结果交给宿主。执行器自身的结果照常返回策略协调器。
         */
        fun reportActionResults(
            executor: ActionExecutor,
            revision: () -> Long,
            onResult: (Long, ActionResult) -> Unit,
        ): ActionExecutor = object : ActionExecutor by executor {
            override fun execute(context: DispatchContext): CompletionStage<ActionResult> {
                val attempt = revision()
                return executor.execute(context).thenApply { result ->
                    result.also { report(context, attempt, it) }
                }
            }

            override fun timeoutResult(context: DispatchContext): ActionResult? {
                val attempt = revision()
                return executor.timeoutResult(context)?.also { report(context, attempt, it) }
            }

            private fun report(context: DispatchContext, attempt: Long, result: ActionResult) {
                if (result.actionId != context.actionId()) return
                val observation = currentActionObservation(context) ?: return
                if (result.status == ActionResult.StatusEnum.REJECTED && !observation.decisionReady) return
                if (revision() != attempt) return
                onResult(attempt, result)
            }
        }

        fun interactionObserver(watch: (Int, InteractionKindEnum) -> AutoCloseable) =
            InteractionObserver { entityId, interaction ->
                try {
                    InteractionWatch.Watching(watch(entityId, interaction))
                } catch (unavailable: IOException) {
                    InteractionWatch.Unavailable(unavailable.message.orEmpty())
                } catch (unsupported: UnsupportedOperationException) {
                    InteractionWatch.Unavailable(unsupported.message.orEmpty())
                }
            }
    }
}
