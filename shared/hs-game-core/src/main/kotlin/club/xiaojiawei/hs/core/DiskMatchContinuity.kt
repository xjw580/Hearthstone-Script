package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.log.*

/**
 * 验证跨文件的同局快照，保留历史与身份，当前实体始终来自新来源。
 * @author 肖嘉威
 * @date 2026/11/8 13:47
 */
class DiskMatchContinuity {
    data class Observation(val frame: GameLogSession.Frame, val identity: LocalPlayerResolver.Resolution)

    private var latest: Observation? = null
    private var pending: Observation? = null
    private var continuation: Observation? = null
    private var rawScope: Pair<String, Long>? = null
    private var rawCursor: EventCursor? = null
    private var history: GameHistory? = null

    val awaitingSnapshot: Boolean get() = pending != null

    fun sourceChanged() {
        pending = latest ?: pending
        latest = null
        continuation = null
        rawScope = null
        rawCursor = null
        history = null
    }

    fun observe(
        frame: GameLogSession.Frame, identity: LocalPlayerResolver.Resolution, caughtUp: Boolean
    ): Observation? {
        val snapshot = frame.snapshot
        val scope = snapshot.version.sessionId to snapshot.version.epoch
        if (continuation != null && rawScope != scope) {
            continuation = null
            history = null
            rawCursor = null
        }
        rawScope = scope
        pending?.let { previous ->
            if (!caughtUp || snapshot.syncStatus !in setOf(SyncStatusEnum.SYNCHRONIZED, SyncStatusEnum.ENDED) ||
                (!frame.decisionReady && snapshot.syncStatus != SyncStatusEnum.ENDED)) return null
            if (sameMatch(previous.frame, frame)) {
                continuation = previous
                history = previous.frame.history.withCompleteness(HistoryCompletenessEnum.GAPPED)
                rawCursor = frame.history.cursor.copy(index = 0)
            }
            pending = null
        }
        val previous = continuation
        val result = if (previous == null) Observation(frame, identity) else {
            val oldVersion = previous.frame.snapshot.version
            val offset = oldVersion.revision + 1
            fun version(value: StateVersion) = StateVersion(oldVersion.sessionId, oldVersion.epoch, offset + value.revision)
            val options = snapshot.options
            val current = GameSnapshot(
                version(snapshot.version),
                snapshot.entities,
                snapshot.currentPlayerId,
                snapshot.step,
                snapshot.syncStatus,
                snapshot.choices,
                OptionsSnapshot(
                    options.availability, options.packetId, options.version?.let(::version),
                    options.options
                ),
                snapshot.gameType,
                snapshot.recoveredRecruitPlayerId
            )
            val interval = frame.history.eventsSince(checkNotNull(rawCursor)) as EventInterval.Available
            var combined = checkNotNull(history)
            val plays = frame.history.plays.associateBy { it.eventCursor.index }
            for (event in interval.events) {
                val play = plays[event.cursor.index]?.let {
                    it.copy(eventCursor = combined.cursor.copy(index = combined.cursor.index + 1))
                }
                combined = combined.append(event.protocol, null, oldVersion.epoch,
                    offset + event.beforeRevision, offset + event.afterRevision, play)
            }
            history = combined
            rawCursor = frame.history.cursor
            val inherited = previous.identity.diskBinding
            val canInherit = inherited != null &&
                identity.reason == "等待起手或英雄候选以识别我方" &&
                snapshot.entities[inherited.entityId]?.tags?.get("PLAYER_ID") == inherited.playerId.toString()
            val binding = (identity.diskBinding ?: inherited.takeIf { canInherit })?.copy(
                sessionId = oldVersion.sessionId, epoch = oldVersion.epoch
            )
            val owner = if (canInherit) inherited!!.playerId else identity.observationPlayerId
            val resolved = if (identity.spectating || previous.identity.spectating) {
                LocalPlayerResolver.Resolution(current.version, null, null, "当前日志处于观战模式", spectating = true)
            } else {
                LocalPlayerResolver.Resolution(
                    current.version,
                    owner.takeIf { caughtUp && current.syncStatus == SyncStatusEnum.SYNCHRONIZED },
                    null, if (canInherit) "已验证重连快照与原对局身份一致" else identity.reason, binding, owner
                )
            }
            Observation(GameLogSession.Frame(current, frame.events, frame.parseDiagnostics, frame.stateDiagnostics,
                frame.decisionReady && caughtUp, combined, frame.mulliganWaitReason), resolved)
        }
        if (caughtUp && result.frame.snapshot.syncStatus in setOf(SyncStatusEnum.SYNCHRONIZED, SyncStatusEnum.ENDED)) latest = result
        return result
    }

    private fun sameMatch(before: GameLogSession.Frame, after: GameLogSession.Frame): Boolean {
        val old = before.snapshot
        val next = after.snapshot
        if (old.syncStatus == SyncStatusEnum.ENDED || old.gameType.isBlank() || old.gameType != next.gameType) return false
        val seed = old.gameEntity?.tags?.get("GAME_SEED")?.takeUnless { it == "0" || it.isBlank() } ?: return false
        if (next.gameEntity?.tags?.get("GAME_SEED") != seed) return false
        if (next.turn < old.turn) return false
        val nextEvents = after.history.eventsSince(after.history.cursor.copy(index = 0)) as EventInterval.Available
        val initialGame = nextEvents.events.mapNotNull { it.protocol as? ProtocolEvent.EntityUpsert }
            .firstOrNull { it.kind == ProtocolEvent.EntityKindEnum.GAME }
        if ((initialGame?.tags?.get("TURN")?.toIntOrNull() ?: 0) <= 0) return false
        if (initialGame?.tags?.get("STEP")?.let { it.startsWith("BEGIN") || it.contains("MULLIGAN") } == true) return false
        val players = old.entities.values.filter { it.cardType == CardTypeEnum.PLAYER }
        if (players.size != 2 || next.entities.values.count { it.cardType == CardTypeEnum.PLAYER } != 2) return false
        if (players.any { player ->
                val other = next.entities[player.id]
                other == null || other.cardType != CardTypeEnum.PLAYER ||
                    player.tags["PLAYER_ID"] != other.tags["PLAYER_ID"] ||
                    player.tags["HERO_ENTITY"] == null || player.tags["HERO_ENTITY"] != other.tags["HERO_ENTITY"]
            }) return false
        fun accounts(frame: GameLogSession.Frame): Map<Int, String> {
            val events = frame.history.eventsSince(frame.history.cursor.copy(index = 0)) as EventInterval.Available
            return events.events.mapNotNull { event ->
                val entity = event.protocol as? ProtocolEvent.EntityUpsert ?: return@mapNotNull null
                if (entity.kind != ProtocolEvent.EntityKindEnum.PLAYER) return@mapNotNull null
                val account = Regex("GameAccountId=\\[([^]]+)]").find(entity.record.rawLine)?.groupValues?.get(1)
                    ?: return@mapNotNull null
                entity.entityId to account
            }.toMap()
        }
        val oldAccounts = accounts(before)
        return oldAccounts.size == 2 && oldAccounts == accounts(after)
    }
}
