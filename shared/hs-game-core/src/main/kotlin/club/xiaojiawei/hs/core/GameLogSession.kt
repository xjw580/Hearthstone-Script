package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.log.*
import java.util.Optional

/**
 * 增量日志处理流水线，要求每个输入来源的序列号连续且不重用。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GameLogSession(sessionId: String) {
    private val parser = PowerLogParser()
    private val reducer = GameStateReducer(sessionId)
    private val sequences = mutableMapOf<String, Long>()
    private var finished = false
    private var history = GameHistory.empty(sessionId, 0)
    private var receivedOrder = 0L
    private val receipts = mutableMapOf<Pair<String, Long>, Long>()
    private var blockDepth = 0

    @Synchronized
    fun accept(record: LogRecord): Frame {
        check(!finished) { "Session input has finished; rebuild before accepting more records" }
        val previous = sequences[record.source]
        if (previous != null && record.sequence != previous + 1) {
            reducer.markDesynchronized("SOURCE_SEQUENCE", "Missing or reordered input in ${record.source}")
            return frame(ParseResult.empty())
        }
        sequences[record.source] = record.sequence
        receipts[record.source to record.sequence] = ++receivedOrder
        return apply(parser.accept(record))
    }

    /** 仅用于有限录制；实时文件轮询到 EOF 时不能结束会话。 */
    @Synchronized
    fun finish(): Frame {
        check(!finished) { "Session input already finished" }
        finished = true
        val parsed = parser.finish()
        applyEvents(parsed)
        // 因果块的闭合情况由解析诊断单独记录；客户端可在未闭合 PLAY 内继续招募直至正常终局。
        if (reducer.hasActiveTaskList() || reducer.pendingCount() != 0 || reducer.pendingTaskListCount() != 0) {
            reducer.markDesynchronized("INCOMPLETE_RECORDING", "Recording ended with unresolved context")
        }
        return frame(parsed)
    }

    private fun apply(parsed: ParseResult): Frame {
        applyEvents(parsed)
        return frame(parsed)
    }

    private fun applyEvents(parsed: ParseResult) {
        parsed.events.forEach { event ->
            if (event is ProtocolEvent.ActionResponse) return@forEach
            val before = reducer.snapshot()
            val after = reducer.apply(event)
            if (after.version.epoch != history.cursor.epoch) {
                history = GameHistory.empty(
                    after.version.sessionId, after.version.epoch,
                    if (event is ProtocolEvent.GameCreated) HistoryCompletenessEnum.COMPLETE else HistoryCompletenessEnum.GAPPED
                )
                blockDepth = 0
            }
            val play = if (event is ProtocolEvent.BlockStarted && event.type == "PLAY" &&
                (blockDepth == 0 || before.gameType == "GT_BATTLEGROUNDS")
            ) {
                val reference = event.entity
                val entity = reference?.entityId?.let(before.entities::get)
                    ?: reference?.name?.takeIf(String::isNotBlank)?.let { name ->
                        before.entities.values.singleOrNull { it.name == name }
                    }
                if (entity?.zone == ZoneEnum.HAND && entity.cardType != CardTypeEnum.HERO_POWER) {
                    CardPlayRecord(
                        entity.controllerId,
                        entity.id,
                        entity.cardId.ifEmpty { null },
                        before.turn.takeIf { it > 0 },
                        history.cursor.copy(index = history.cursor.index + 1),
                        event.record.source,
                        event.record.sequence
                    )
                } else null
            } else null
            history = history.append(
                event, receipts[event.record().source to event.record().sequence],
                before.version.epoch, before.version.revision, after.version.revision, play
            )
            when (event) {
                is ProtocolEvent.TimelineResetObserved -> if (event.authoritative &&
                    event.marker == ProtocolEvent.ResetMarkerEnum.GAME_RESET_BLOCK
                ) blockDepth = 0

                is ProtocolEvent.BlockStarted -> blockDepth++
                is ProtocolEvent.BlockEnded -> blockDepth = (blockDepth - 1).coerceAtLeast(0)
                else -> Unit
            }
        }
        if (parsed.diagnostics.any { it.severity == ParseDiagnostic.SeverityEnum.ERROR }) {
            reducer.markDesynchronized(
                "PROTOCOL_ERROR",
                "Malformed or incomplete protocol input; inspect parse diagnostics"
            )
        }
        receipts.keys.retainAll(parser.retainedEventRecords().mapTo(hashSetOf()) { it.source to it.sequence })
    }

    private fun frame(parsed: ParseResult): Frame {
        val snapshot = reducer.snapshot()
        if (snapshot.syncStatus == SyncStatusEnum.DESYNCHRONIZED)
            history = history.withCompleteness(HistoryCompletenessEnum.GAPPED)
        val pendingPacket = !finished && parser.hasPendingPacket()
        val ready = !finished && !pendingPacket && reducer.isDecisionReady()
        val waitReason = when {
            ready || !snapshot.step.contains("MULLIGAN") -> null
            finished -> "日志输入已结束"
            pendingPacket -> "协议包尚未接收完整"
            else -> reducer.mulliganWaitDetail()
        }
        return Frame(
            snapshot, parsed.events, parsed.diagnostics, reducer.drainDiagnostics(),
            ready, history, waitReason
        )
    }

    @Synchronized
    fun snapshot(): GameSnapshot = reducer.snapshot()

    @Synchronized
    fun acceptOptionsManifest(header: LogRecord, manifest: OptionsManifest): Frame {
        check(!finished) { "session input has finished" }
        return apply(parser.acceptOptionsManifest(header, manifest))
    }

    @Synchronized
    fun pendingOptionsHeader(): Optional<LogRecord> = parser.pendingOptionsHeader()

    /** 磁盘稳态策略只暂定发布 Options，实体、选择和任务块仍要求各自协议边界。 */
    @Synchronized
    fun publishStableDiskOptions(): Frame {
        check(!finished) { "session input has finished" }
        return apply(parser.publishStableDiskOptions())
    }

    @Synchronized
    fun revokeStableDiskOptions(): Frame {
        check(!finished) { "session input has finished" }
        return apply(parser.revokeStableDiskOptions())
    }

    /** 数据丢失必须显式使状态失去同步，不能继续授权动作。 */
    @Synchronized
    fun inputFailed(code: String, message: String?): Frame {
        reducer.markDesynchronized(code, message)
        return frame(ParseResult.empty())
    }

    @Synchronized
    fun beginRebuild() {
        parser.reset()
        sequences.clear()
        finished = false
        reducer.beginRebuild()
        val version = reducer.snapshot().version
        history = GameHistory.empty(version.sessionId, version.epoch)
        receipts.clear()
        blockDepth = 0
    }

    class Frame(
        val snapshot: GameSnapshot, events: List<ProtocolEvent>, parseDiagnostics: List<ParseDiagnostic>,
        stateDiagnostics: List<StateDiagnostic>, val decisionReady: Boolean,
        val history: GameHistory = GameHistory.empty(snapshot.version.sessionId, snapshot.version.epoch),
        val mulliganWaitReason: String? = null,
    ) {
        val events: List<ProtocolEvent> = java.util.List.copyOf(events)
        val parseDiagnostics: List<ParseDiagnostic> = java.util.List.copyOf(parseDiagnostics)
        val stateDiagnostics: List<StateDiagnostic> = java.util.List.copyOf(stateDiagnostics)
        fun snapshot() = snapshot
        fun events() = events
        fun parseDiagnostics() = parseDiagnostics
        fun stateDiagnostics() = stateDiagnostics
        fun decisionReady() = decisionReady
        override fun equals(other: Any?) = other is Frame && snapshot == other.snapshot && events == other.events &&
                parseDiagnostics == other.parseDiagnostics && stateDiagnostics == other.stateDiagnostics &&
                decisionReady == other.decisionReady && history == other.history

        override fun hashCode() =
            java.util.Objects.hash(snapshot, events, parseDiagnostics, stateDiagnostics, decisionReady, history)

        override fun toString() =
            "Frame(snapshot=$snapshot, events=$events, parseDiagnostics=$parseDiagnostics, stateDiagnostics=$stateDiagnostics, decisionReady=$decisionReady)"
    }
}
