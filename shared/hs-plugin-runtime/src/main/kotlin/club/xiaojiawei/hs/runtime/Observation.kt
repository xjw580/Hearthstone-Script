package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.log.GameHistory
import club.xiaojiawei.hs.sdk.GameObservation
import club.xiaojiawei.hs.sdk.VisualObservation
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong

/**
 * 输入适配器发布的状态快照及协议就绪边界。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class Observation(
    val snapshot: GameSnapshot,
    val decisionReady: Boolean,
    val history: GameHistory = GameHistory.empty(snapshot.version.sessionId, snapshot.version.epoch),
    val visual: VisualObservation = VisualObservation.unavailable("宿主未提供视觉观测"),
    val visualRevision: Long = 0,
    val scopeActive: Boolean = true,
    val remainingTurnTime: () -> Duration? = { null },
) {
    val id: Long = nextId.incrementAndGet()
    fun forPlayer(playerId: Int) = GameObservation(id, snapshot, history, visual, playerId, visualRevision)
    fun snapshot() = snapshot
    fun decisionReady() = decisionReady

    companion object {
        private val nextId = AtomicLong()
    }
}
