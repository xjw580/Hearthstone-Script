package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.log.LogRecord
import club.xiaojiawei.hs.log.ProtocolEvent

/**
 * 普通对局根据起手候选的双边可见性识别我方，酒馆战棋根据本地英雄候选识别。
 * 逐行重放可以恢复同局身份。
 * 观战、日志未追平、状态不同步时保留观察能力，但不发布可操作玩家。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DiskPlayerBindingTracker(private val initialSpectating: Boolean = false) {
    private var scope: Pair<String, Long>? = null
    private var binding: DiskPlayerBinding? = null
    var spectating = initialSpectating
        private set
    private var waitingForNewGame = false
    private var conflict = false

    @Synchronized
    fun accept(record: LogRecord, frame: GameLogSession.Frame) {
        // 新读取序列从选定起点之前的观战状态开始收集身份。
        if (record.sequence == 1L) {
            scope = null
            binding = null
            spectating = initialSpectating
            waitingForNewGame = false
            conflict = false
        }
        val snapshot = frame.snapshot
        val nextScope = snapshot.version.sessionId to snapshot.version.epoch
        if (scope != nextScope) {
            val rewind = scope?.first == nextScope.first && scope?.second?.plus(1) == nextScope.second &&
                    frame.events.any { it is ProtocolEvent.TimelineResetObserved } &&
                    frame.events.none { it is ProtocolEvent.GameCreated }
            binding = if (rewind) binding?.copy(epoch = nextScope.second) else null
            if (!rewind) conflict = false
            scope = nextScope
        }
        if (frame.events.any { it is ProtocolEvent.GameCreated }) waitingForNewGame = false
        when {
            record.rawLine.contains("Begin Spectating") || record.rawLine.contains("Start Spectator") -> {
                spectating = true
                binding = null
            }

            record.rawLine.contains("End Spectator") -> {
                spectating = false
                waitingForNewGame = true
                binding = null
            }
        }
        if (spectating || waitingForNewGame || conflict || !snapshot.step.contains("MULLIGAN")) return
        val players = snapshot.entities.values.filter { it.cardType == CardTypeEnum.PLAYER }
        val playerIds = players.mapNotNull { it.tags["PLAYER_ID"]?.toInt()?.takeIf { id -> id > 0 } }
        if (players.size != 2 || playerIds.distinct().size != 2) return
        val choices =
            snapshot.choices.values.filter { it.kind == ChoiceKindEnum.MULLIGAN && it.status != ChoiceStatusEnum.CANCELLED }
        val candidate = if (snapshot.gameType == "GT_BATTLEGROUNDS") {
            choices.singleOrNull { choice ->
                choice.status == ChoiceStatusEnum.OFFERED && choice.minChoices == 1 && choice.maxChoices == 1 &&
                        choice.playerId in playerIds && choice.offeredEntityIds.isNotEmpty() &&
                        choice.offeredEntityIds.all { id ->
                            val hero = snapshot.entities[id]
                            hero != null && hero.cardType == CardTypeEnum.HERO &&
                                    hero.isControlledBy(choice.playerId) && hero.cardId.isNotBlank()
                        }
            }
        } else ordinaryMulliganCandidate(snapshot, choices, playerIds)
        if (candidate == null) return
        val local = players.single { it.tags["PLAYER_ID"] == candidate.playerId.toString() }
        val inferred =
            DiskPlayerBinding(snapshot.version.sessionId, snapshot.version.epoch, candidate.playerId, local.id)
        if (binding != null && binding != inferred) conflict = true else binding = inferred
    }

    private fun ordinaryMulliganCandidate(
        snapshot: GameSnapshot, choices: List<ChoiceSnapshot>, playerIds: List<Int>
    ): ChoiceSnapshot? {
        if (choices.size != 2 || choices.map { it.playerId }.toSet() != playerIds.toSet()) return null
        fun cards(choice: ChoiceSnapshot): List<EntitySnapshot>? {
            if (choice.offeredEntityIds.size < 3) return null
            val values = choice.offeredEntityIds.map { snapshot.entities[it] ?: return null }
            if (values.any { !it.isControlledBy(choice.playerId) }) return null
            return values.filter { !it.isCoin }
                .takeIf { it.size >= 3 }
        }
        return choices.singleOrNull { choice ->
            if (choice.status != ChoiceStatusEnum.OFFERED) return@singleOrNull false
            val own = cards(choice) ?: return@singleOrNull false
            val other = cards(choices.single { it.playerId != choice.playerId }) ?: return@singleOrNull false
            own.all { it.cardId.isNotBlank() } && other.all { it.cardId.isBlank() }
        }
    }

    @Synchronized
    fun resolve(snapshot: GameSnapshot, caughtUp: Boolean): LocalPlayerResolver.Resolution {
        val established = binding
        val reason = when {
            spectating -> "当前日志处于观战模式"
            waitingForNewGame -> "观战已结束，等待新对局身份"
            conflict -> "同局起手身份存在冲突"
            established == null -> "等待起手或英雄候选以识别我方"
            !established.matches(snapshot.version, established.playerId) -> "磁盘身份不属于当前对局"
            snapshot.syncStatus !in setOf(SyncStatusEnum.SYNCHRONIZED, SyncStatusEnum.ENDED) -> "对局状态尚不可操作"
            snapshot.entities[established.entityId]?.tags?.get("PLAYER_ID") != established.playerId.toString() -> "我方玩家实体映射已变化"
            else -> null
        }
        return LocalPlayerResolver.Resolution(
            snapshot.version,
            if (reason == null && caughtUp && snapshot.syncStatus == SyncStatusEnum.SYNCHRONIZED) established!!.playerId else null,
            null,
            reason ?: when {
                snapshot.syncStatus == SyncStatusEnum.ENDED -> "对局已结束，保留已验证观测归属"
                !caughtUp -> "等待磁盘日志追平"
                else -> "已根据起手或英雄候选自动识别我方"
            },
            established,
            if (reason == null) established!!.playerId else null,
            spectating = spectating
        )
    }
}
