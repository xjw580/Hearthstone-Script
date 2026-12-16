package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.*
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.function.Supplier

/**
 * 决策期间的固定边界、最新发布观测与就绪等待
 * @author 肖嘉威
 * @date 2026/10/28 21:38
 */
internal class LiveDecisionObservations(
    private val initial: Observation,
    private val playerId: Int,
    private val cancellation: Cancellation,
    private val deadline: Instant,
    private val clock: Clock,
    private val latest: Supplier<Observation?>,
    private val observer: InteractionObserver,
    private val changes: Object,
) : DecisionObservations {
    private var published = initial

    override fun remainingTurnTime(): Double {
        val remaining = latest.get()?.remainingTurnTime?.invoke() ?: return Double.POSITIVE_INFINITY
        return remaining.seconds.toDouble() + remaining.nano / 1_000_000_000.0
    }

    override fun observe(): GameObservation = synchronized(changes) {
        val current = current()
        if (current.decisionReady) published = current
        published.forPlayer(playerId)
    }

    override fun awaitReady(entityId: Int, interaction: InteractionKindEnum, timeout: Duration): AwaitReadyResult {
        val started = System.nanoTime()
        val startedAt = clock.instant()
        val expiresAt = minOf(deadline, startedAt.plus(timeout))
        val budget = Duration.between(startedAt, expiresAt).toNanos().coerceAtLeast(0)
        fun remainingNanos() = minOf(
            budget - (System.nanoTime() - started),
            Duration.between(clock.instant(), expiresAt).toNanos()
        )

        val atEntry = current()
        val subscription = if (timeout.isZero) null else when (val watch = observer.watch(entityId, interaction)) {
            is InteractionWatch.Unavailable -> {
                val current = current()
                if (current.decisionReady) published = current
                if (remainingNanos() <= 0)
                    return AwaitReadyResult.TimedOut(published.forPlayer(playerId))
                return AwaitReadyResult.Unavailable(watch.reason)
            }

            is InteractionWatch.Watching -> watch.subscription
        }
        subscription.use {
            synchronized(changes) {
                while (true) {
                    val current = if (timeout.isZero) atEntry else current()
                    if (current.decisionReady) published = current
                    val entity = current.snapshot.entities[entityId]
                        ?: return AwaitReadyResult.Invalidated("目标实体已离开当前观测")
                    val expectedZone = if (interaction == InteractionKindEnum.PLAY_CARD) ZoneEnum.HAND else ZoneEnum.PLAY
                    if (entity.controllerId != playerId || entity.zone != expectedZone)
                        return AwaitReadyResult.Invalidated("实体归属或所在区域已变化")
                    if (interaction == InteractionKindEnum.ATTACK && entity.cardType !in setOf(CardTypeEnum.MINION, CardTypeEnum.HERO) ||
                        interaction == InteractionKindEnum.USE_POWER && entity.cardType !in setOf(CardTypeEnum.HERO_POWER, CardTypeEnum.LOCATION))
                        return AwaitReadyResult.Invalidated("实体类型不适用于所请求操作")
                    val view = published.forPlayer(playerId)
                    val remaining = remainingNanos()
                    if (remaining <= 0 && (!timeout.isZero || !clock.instant().isBefore(deadline)))
                        return AwaitReadyResult.TimedOut(view)
                    current.visual.unavailableReason?.let { return AwaitReadyResult.Unavailable(it) }
                    val state = view.readiness(entityId, interaction)
                    if (state.availability != VisualAvailabilityEnum.AVAILABLE)
                        return AwaitReadyResult.Unavailable(state.reason)
                    if (current.decisionReady && current.visual.frameId != null && current.visual.capturedAt != null &&
                        state.readiness == ReadinessEnum.READY)
                        return AwaitReadyResult.Ready(view)
                    if (remaining <= 0) return AwaitReadyResult.TimedOut(view)
                    try {
                        changes.wait(remaining / 1_000_000, (remaining % 1_000_000).toInt())
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw CancellationException("等待就绪已取消").apply { initCause(interrupted) }
                    }
                }
            }
        }
    }

    private fun current(): Observation {
        cancellation.throwIfCancelled()
        val current = latest.get() ?: throw CancellationException("游戏观测不可用")
        if (!current.scopeActive) throw CancellationException("策略观测所属会话已取消")
        DecisionBoundary.reason(initial.snapshot, current.snapshot, playerId)?.let { throw CancellationException(it) }
        return current
    }
}

/**
 * 普通日志更新之外使一次交互失效的请求边界
 * @author 肖嘉威
 * @date 2026/10/28 21:38
 */
internal object DecisionBoundary {
    fun reason(before: GameSnapshot, after: GameSnapshot, playerId: Int): String? = when {
        before.version.sessionId != after.version.sessionId || before.version.epoch != after.version.epoch -> "游戏会话已变化"
        after.syncStatus != SyncStatusEnum.SYNCHRONIZED -> "游戏状态已失同步或结束"
        before.currentPlayerId != after.currentPlayerId || before.turn != after.turn -> "回合已变化"
        before.step != after.step -> "游戏阶段已变化"
        before.gameType == "GT_BATTLEGROUNDS" &&
                before.battlegrounds(playerId).phase != after.battlegrounds(playerId).phase -> "酒馆阶段已变化"

        else -> choiceBoundary(before, after, playerId)
    }

    private fun choiceBoundary(before: GameSnapshot, after: GameSnapshot, playerId: Int): String? {
        val original = ChoiceRequestState.offered(before, playerId)
        val current = ChoiceRequestState.offered(after, playerId)
        if (original.size != current.size || original.any { offer -> current.none { it.id == offer.id && it.kind == offer.kind } })
            return "选择请求已变化"
        if (current.isEmpty() && (ChoiceRequestState.otherPlayerHasShownGeneral(before, playerId) ||
                    ChoiceRequestState.otherPlayerHasShownGeneral(after, playerId)))
            return "对手正在处理选择"
        return null
    }
}
