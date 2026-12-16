package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.log.EventInterval
import club.xiaojiawei.hs.log.ProtocolEvent
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 跟踪实时观测的本方对局及其结算。
 * @author 肖嘉威
 * @date 2026/11/26 12:43
 */
class ObservedGameTracker<T>(
    private val isBattlegrounds: (T?) -> Boolean,
    private val clock: Clock = Clock.systemUTC(),
    private val nanoTime: () -> Long = System::nanoTime,
) {
    data class GameKey(val sessionId: String, val epoch: Long) {
        companion object {
            fun of(version: StateVersion) = GameKey(version.sessionId, version.epoch)
        }
    }

    enum class OutcomeEnum { WON, LOST, TIED, UNKNOWN }

    data class Completed<T>(
        val key: GameKey,
        val version: StateVersion,
        val plan: T?,
        val observedPlayerName: String,
        val outcome: OutcomeEnum,
        val observedStart: Instant,
        val observedEnd: Instant,
        val observedDuration: Duration,
    )

    data class Update<T>(val inGame: Boolean, val completed: Completed<T>? = null)

    private data class Active<T>(
        val key: GameKey,
        val playerEntityId: Int,
        val playerId: Int,
        val name: String,
        val started: Instant,
        val startedNanos: Long,
        val plan: T?,
    )

    private var active: Active<T>? = null
    private var lastKey: GameKey? = null
    private var suppressed: GameKey? = null
    private var interrupted = false

    @Synchronized
    fun observe(
        frame: GameLogSession.Frame,
        caughtUp: Boolean,
        identity: LocalPlayerResolver.Resolution?,
        plan: T?,
    ): Update<T> {
        val snapshot = frame.snapshot
        val key = GameKey.of(snapshot.version)
        if (key != lastKey) {
            val events = frame.history.eventsSince(frame.history.cursor.copy(index = 0)) as? EventInterval.Available
            val rewinding = key.sessionId == lastKey?.sessionId && key.epoch == lastKey?.epoch?.plus(1) &&
                    (frame.events.any { it is ProtocolEvent.TimelineResetObserved } ||
                            events?.events?.any { it.protocol is ProtocolEvent.TimelineResetObserved && it.beforeEpoch == lastKey?.epoch } == true)
            active = if (rewinding) active?.copy(key = key) else null
            suppressed = null
            lastKey = key
            interrupted = rewinding
        }
        if (snapshot.syncStatus == SyncStatusEnum.RECOVERING) return unavailable()
        if (snapshot.syncStatus == SyncStatusEnum.DESYNCHRONIZED) {
            suppressed = key
            active = null
            return Update(false)
        }
        if (!caughtUp) return Update(active != null && !interrupted)
        if (interrupted) {
            val previous = active
            if (previous != null && (identity?.version != snapshot.version ||
                        identity.playerEntityId() != previous.playerEntityId ||
                        identity.observationPlayerId != previous.playerId ||
                        (snapshot.syncStatus != SyncStatusEnum.ENDED && !identity.resolved()))
            ) return Update(false)
            interrupted = false
        }
        if (snapshot.syncStatus == SyncStatusEnum.ENDED) {
            val previous = active
            active = null
            suppressed = key
            if (previous == null || previous.key != key) return Update(false)
            val entity = snapshot.entities[previous.playerEntityId]
            val sameIdentity = entity?.tags?.get("PLAYER_ID") == previous.playerId.toString()
            val outcome = if (!sameIdentity) OutcomeEnum.UNKNOWN else if (isBattlegrounds(previous.plan)) {
                val heroId = entity.tags["HERO_ENTITY"]
                val ranks = snapshot.entities.values.filter {
                    heroId != null && it.cardType == CardTypeEnum.HERO && it.tags["COPIED_FROM_ENTITY_ID"] == heroId &&
                            it.tags["PLAYER_ID"] == previous.playerId.toString()
                }.mapNotNull { it.tags["PLAYER_LEADERBOARD_PLACE"]?.toIntOrNull() }.distinct()
                when (ranks.singleOrNull()) {
                    in 1..4 -> OutcomeEnum.WON
                    in 5..8 -> OutcomeEnum.LOST
                    else -> OutcomeEnum.UNKNOWN
                }
            } else when (entity.tags["PLAYSTATE"]) {
                "WON" -> OutcomeEnum.WON
                "LOST" -> OutcomeEnum.LOST
                "TIED" -> OutcomeEnum.TIED
                else -> OutcomeEnum.UNKNOWN
            }
            val elapsed = Duration.ofNanos((nanoTime() - previous.startedNanos).coerceAtLeast(0))
            return Update(
                false, Completed(
                    key, snapshot.version, previous.plan, previous.name, outcome,
                    previous.started, clock.instant(), elapsed
                )
            )
        }
        if (suppressed == key) return Update(false)
        if (active == null) {
            if (identity == null || !identity.resolved() || identity.version != snapshot.version) return Update(false)
            val playerId = identity.playerId ?: return Update(false)
            val player = snapshot.entities[identity.playerEntityId()]?.takeIf {
                it.tags["PLAYER_ID"] == playerId.toString()
            } ?: return Update(false)
            active = Active(key, player.id, playerId, player.name, clock.instant(), nanoTime(), plan)
        }
        return Update(true)
    }

    @Synchronized
    fun unavailable(): Update<T> {
        interrupted = true
        return Update(false)
    }

    @Synchronized
    fun finishIfTracked(
        frame: GameLogSession.Frame,
        caughtUp: Boolean,
        identity: LocalPlayerResolver.Resolution,
    ): Update<T> {
        val snapshot = frame.snapshot
        unavailable()
        if (!caughtUp || snapshot.syncStatus != SyncStatusEnum.ENDED || active?.key != GameKey.of(snapshot.version)) return Update(
            false
        )
        return observe(frame, true, identity, null)
    }
}
