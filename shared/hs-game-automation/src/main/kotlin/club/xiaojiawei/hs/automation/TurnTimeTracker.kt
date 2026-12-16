package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.log.ProtocolEvent
import java.time.Duration

/**
 * 根据实时日志估算回合剩余时间
 * @author 肖嘉威
 * @date 2026/11/19 17:26
 */
class TurnTimeTracker(private val nanoTime: () -> Long = System::nanoTime) {
    private var previous: GameSnapshot? = null
    private var playerId: Int? = null
    private var caughtUp = false
    private var lastSequence = -1L
    private var startedAt = 0L
    private var duration: Duration? = null
    private var gapBefore: GameSnapshot? = null
    private var gapStartedAt = 0L

    @Synchronized
    fun observe(frame: GameLogSession.Frame, localPlayerId: Int?, isCaughtUp: Boolean) {
        val snapshot = frame.snapshot
        val before = previous
        if (before != null && (before.version.sessionId != snapshot.version.sessionId ||
                    before.version.epoch != snapshot.version.epoch) ||
            localPlayerId != null && playerId != localPlayerId || isCaughtUp && localPlayerId == null
        ) {
            duration = null
            lastSequence = -1
            caughtUp = false
            gapBefore = null
        }
        previous = snapshot
        if (localPlayerId != null || isCaughtUp) playerId = localPlayerId
        if (snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED || isCaughtUp && localPlayerId == null) {
            duration = null
            caughtUp = false
            gapBefore = null
            return
        }
        if (!isCaughtUp) {
            if (caughtUp && before != null) {
                gapBefore = before
                gapStartedAt = nanoTime()
            }
            if (!sameTurn(before, snapshot, playerId) || timingChanged(frame)) duration = null
            caughtUp = false
            return
        }
        if (!caughtUp) {
            val gap = gapBefore
            gapBefore = null
            val id = localPlayerId ?: return
            if (!sameTurn(before, snapshot, id) || gap != null && timingChanged(frame)) duration = null
            if (gap != null && snapshot.currentPlayerId == id && snapshot.step == "MAIN_ACTION" &&
                (gap.currentPlayerId != id || gap.step != "MAIN_ACTION" ||
                        gap.turn > 0 && snapshot.turn > 0 && gap.turn != snapshot.turn)
            ) {
                duration = snapshot.player(id).entity?.tags?.get("TIMEOUT")?.toLongOrNull()
                    ?.takeIf { it >= 0 }?.let(Duration::ofSeconds)
                startedAt = gapStartedAt
            }
            caughtUp = true
            return
        }
        localPlayerId ?: return
        val active = snapshot.currentPlayerId == localPlayerId && snapshot.step == "MAIN_ACTION"
        val wasActive = before?.currentPlayerId == localPlayerId && before.step == "MAIN_ACTION"
        val newTurn = before != null && active && (!wasActive || before.turn != snapshot.turn)
        if (!active || newTurn) duration = null

        val player = snapshot.player(localPlayerId).entity ?: return
        if (newTurn) {
            duration = player.tags["TIMEOUT"]?.toLongOrNull()?.takeIf { it >= 0 }?.let(Duration::ofSeconds)
            startedAt = nanoTime()
        }
        if (!active) return
        frame.events.filterIsInstance<ProtocolEvent.TagChanged>().forEach { event ->
            if (event.record.sequence <= lastSequence) return@forEach
            if (event.tag != "TIMEOUT") return@forEach
            if (event.entity.entityId != player.id && (event.entity.entityId != null || event.entity.name != player.name))
                return@forEach
            lastSequence = event.record.sequence
            val seconds = event.value.toLongOrNull()
            duration = seconds?.takeIf { it >= 0 }?.let(Duration::ofSeconds)
            startedAt = nanoTime()
        }
    }

    private fun sameTurn(before: GameSnapshot?, after: GameSnapshot, id: Int?): Boolean =
        before != null && id != null && before.turn > 0 && before.turn == after.turn &&
                before.currentPlayerId == id && after.currentPlayerId == id &&
                before.step == "MAIN_ACTION" && after.step == "MAIN_ACTION" &&
                before.player(id).entity?.tags?.get("TIMEOUT")?.let {
                    it == after.player(id).entity?.tags?.get("TIMEOUT")
                } == true

    private fun timingChanged(frame: GameLogSession.Frame): Boolean = frame.events.any {
        it is ProtocolEvent.TagChanged && it.tag in setOf("STEP", "TURN", "CURRENT_PLAYER", "TIMEOUT")
    }

    @Synchronized
    fun remaining(): Duration? {
        if (!caughtUp) return null
        val initial = duration ?: return null
        val elapsed = Duration.ofNanos((nanoTime() - startedAt).coerceAtLeast(0))
        return if (elapsed >= initial) Duration.ZERO else initial.minus(elapsed)
    }

    @Synchronized
    fun clear() {
        previous = null
        playerId = null
        caughtUp = false
        gapBefore = null
        lastSequence = -1
        duration = null
    }
}
