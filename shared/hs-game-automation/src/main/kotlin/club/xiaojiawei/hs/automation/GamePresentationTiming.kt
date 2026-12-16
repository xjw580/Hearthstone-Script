package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.GameSnapshot
import java.time.Duration
import java.time.Instant

/**
 * 宿主界面动画时间轴；协议状态到达不等于客户端已完成动画。
 * 等待发生在请求策略决策之前，不占用动作执行或反馈时限。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GamePresentationTiming(private val delay: (GameSnapshot) -> Duration = ::presentationDelay) {
    companion object {
        fun presentationDelay(snapshot: GameSnapshot): Duration = Duration.ZERO
    }

    private data class Phase(val session: String, val epoch: Long, val step: String, val turn: Int, val player: Int?)
    private var phase: Phase? = null
    private var readyAt = Instant.MIN

    fun ready(snapshot: GameSnapshot, now: Instant): Boolean {
        val next = Phase(snapshot.version.sessionId, snapshot.version.epoch, snapshot.step,
            snapshot.turn, snapshot.currentPlayerId)
        if (next != phase) {
            phase = next
            readyAt = now.plus(delay(snapshot))
        }
        return !now.isBefore(readyAt)
    }
}
