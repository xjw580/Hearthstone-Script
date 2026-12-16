package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.log.ProtocolEvent
import java.io.IOException
import java.lang.AutoCloseable
import java.util.Objects

/** 由宿主轮询并重建内存日志流，不启动线程、JNI、插件或游戏输入。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class MemoryPowerLogReader @JvmOverloads constructor(
    source: ChannelSource,
    sessionId: String,
    private val maxLineBytes: Int = 1024 * 1024,
    private val diskLog: Boolean = false,
    private val currentProducer: String? = null,
    private val previousGame: ChannelSource.Cursor? = null,
    private val onWritePosition: ((ChannelSource.Identity, Long) -> Unit)? = null,
) : AutoCloseable {
    companion object {
        const val CHANNEL_HISTORY_MISSING = "CHANNEL_HISTORY_MISSING"
    }

    enum class SourceStatusEnum {
        CATCHING_UP, CAUGHT_UP, WAITING_FOR_LINE, WAITING_FOR_GAME, UNAVAILABLE
    }

    class SourceDiagnostic(override val code: String, override val message: String) : PowerLogSourceDiagnostic {
        fun code() = code
        fun message() = message
        override fun equals(other: Any?): Boolean = other is SourceDiagnostic && code == other.code && message == other.message
        override fun hashCode() = java.util.Objects.hash(code, message)
        override fun toString() = "SourceDiagnostic(code=$code, message=$message)"
    }

    /** bytesRead 统计实际处理的负载字节，包括先前轮询遗留的缓冲字节。  */
    class PollResult @JvmOverloads constructor(
        frame: GameLogSession.Frame,
        linesRead: Int,
        bytesRead: Int,
        caughtUp: Boolean,
        sourceStatus: SourceStatusEnum,
        sourceDiagnostics: List<SourceDiagnostic>,
        val logIdentity: LocalPlayerResolver.Resolution,
        val producerSession: String? = null,
        val historyTruncated: Boolean = false,
        override val historyBoundaryMissing: Boolean = false,
        override val liveActivity: PowerLogActivityEnum? = null
    ) : PowerLogPollResult {
        override val available get() = sourceStatus != SourceStatusEnum.UNAVAILABLE
        override val frame: GameLogSession.Frame
        override val linesRead: Int
        override val bytesRead: Int
        override val caughtUp: Boolean
        val sourceStatus: SourceStatusEnum
        override val sourceDiagnostics: List<SourceDiagnostic>

        init {
            this.sourceStatus = sourceStatus
            this.caughtUp = caughtUp
            this.bytesRead = bytesRead
            this.linesRead = linesRead
            this.frame = frame
            var sourceDiagnostics = sourceDiagnostics
            sourceDiagnostics = java.util.List.copyOf<SourceDiagnostic>(sourceDiagnostics)
            this.sourceDiagnostics = sourceDiagnostics
        }
    
        fun frame() = frame
        fun linesRead() = linesRead
        fun bytesRead() = bytesRead
        fun caughtUp() = caughtUp
        fun sourceStatus() = sourceStatus
        fun sourceDiagnostics() = sourceDiagnostics
        override fun equals(other: Any?): Boolean =
            other is PollResult && frame == other.frame && linesRead == other.linesRead && bytesRead == other.bytesRead && caughtUp == other.caughtUp && sourceStatus == other.sourceStatus && sourceDiagnostics == other.sourceDiagnostics && logIdentity == other.logIdentity &&
                    producerSession == other.producerSession && historyTruncated == other.historyTruncated &&
                    historyBoundaryMissing == other.historyBoundaryMissing && liveActivity == other.liveActivity

        override fun hashCode() = java.util.Objects.hash(
            frame,
            linesRead,
            bytesRead,
            caughtUp,
            sourceStatus,
            sourceDiagnostics,
            logIdentity, producerSession, historyTruncated, historyBoundaryMissing, liveActivity
        )

        override fun toString() =
            "PollResult(frame=$frame, linesRead=$linesRead, bytesRead=$bytesRead, caughtUp=$caughtUp, sourceStatus=$sourceStatus, sourceDiagnostics=$sourceDiagnostics, logIdentity=$logIdentity, producerSession=$producerSession, historyTruncated=$historyTruncated, historyBoundaryMissing=$historyBoundaryMissing, liveActivity=$liveActivity)"
    }

    private val source: ChannelSource
    private val session: GameLogSession
    private val input: PowerLogInput
    private var cursor: ChannelSource.Cursor? = null
    private var buffered: ByteArray = ByteArray(0)
    private var bufferedPosition = 0
    private var refreshActivityBoundary = false
    private var historyTruncated = false
    private var awaitingCreation = currentProducer != null
    private var reportMissingOpening = false
    private val optionsTail = LogOptionsTail<Long>()
    private var identitySource: ChannelSource.Identity? = null
    var exhaustedDiskSource: ChannelSource.Identity? = null
        private set
    private var logPlayers = DiskPlayerBindingTracker()
    private var unconfirmedBatch: Batch? = null
    private var reportedUnavailable = false
    private var closed = false
    private var confirmedFrame: GameLogSession.Frame

    init {
        this.source = Objects.requireNonNull<ChannelSource>(source, "source")
        this.session = GameLogSession(sessionId)
        input = PowerLogInput(session, maxLineBytes)
        confirmedFrame = input.lastFrame
    }

    val consumedCursor: ChannelSource.Cursor?
        get() = cursor?.let { it.copy(nextByteSequence = it.nextByteSequence - (buffered.size - bufferedPosition)) }

    private fun locateCurrentGame(producer: String): Boolean {
        val boundary = source.read(null, 0)
        if (boundary.identity?.session != producer || boundary.status != ChannelSource.StatusEnum.EMPTY) return false
        onWritePosition?.invoke(boundary.identity, boundary.writeByteSequence)
        val start = PowerLogStart.locate(source, boundary, maxLineBytes, previousGame) ?: return false
        cursor = ChannelSource.Cursor(boundary.identity, start.offset)
        identitySource = boundary.identity
        logPlayers = DiskPlayerBindingTracker(start.spectating)
        historyTruncated = boundary.oldestByteSequence > 0
        input.reset(written = boundary.writeByteSequence, ended = start.ended)
        reportMissingOpening = start.missingOpening
        if (start.missingOpening) input.waitForOpening()
        if (diskLog && start.capacityReached) exhaustedDiskSource = boundary.identity
        return true
    }

    /**
     * 恢复轮询时从当时的写入位置重新收集现场活动，保留未消费的日志以重建快照。
     */
    @Synchronized
    fun requireFreshActivity() {
        refreshActivityBoundary = true
    }

    @Synchronized
    fun stillExhausted(source: ChannelSource.Identity): Boolean {
        if (closed || exhaustedDiskSource != source) return false
        val chunk = checkedRead(0)
        return chunk.identity == source && chunk.status in setOf(ChannelSource.StatusEnum.EMPTY, ChannelSource.StatusEnum.DATA)
    }

    /** 保留 UTF-8 及不完整行；读取和证据解析异常直接向调用方抛出。 */
    @Synchronized
    @Throws(IOException::class)
    fun poll(maxLines: Int, maxBytes: Int): PollResult {
        check(!closed) { "Memory log reader is closed" }
        require(maxLines > 0 && maxBytes > 0) { "poll budgets must be positive" }
        if (cursor == null && currentProducer != null && !locateCurrentGame(currentProducer)) return unavailable()
        val pending = unconfirmedBatch
        val chunk = checkedRead(if (pending != null || bufferedPosition < buffered.size) 0 else maxBytes)
        if (chunk.status == ChannelSource.StatusEnum.UNAVAILABLE) return unavailable()
        if (refreshActivityBoundary) {
            input.attachedAt = chunk.writeByteSequence()
            refreshActivityBoundary = false
            pending?.liveActivity = null
        }
        if (pending != null) {
            unconfirmedBatch = null
            pending.lines = 0
            pending.bytes = 0
            return finishPoll(pending, chunk)
        }
        val batch = Batch()
        if (chunk.status == ChannelSource.StatusEnum.REPLACED || chunk.status == ChannelSource.StatusEnum.OVERRUN) {
            val loss = chunk.status == ChannelSource.StatusEnum.OVERRUN
            reset(chunk.identity(), chunk.oldestByteSequence(), chunk.writeByteSequence())
            diagnostic(
                batch, if (loss) "CHANNEL_OVERRUN" else "CHANNEL_REPLACED",
                if (loss)
                    "Unread memory bytes were overwritten; rebuilding from a complete game boundary"
                else
                    "Memory producer session or channel generation changed"
            )
            if (loss || chunk.oldestByteSequence() > 0) markGap(batch)
            return result(
                batch,
                false,
                if (input.waitingForGame) SourceStatusEnum.WAITING_FOR_GAME else SourceStatusEnum.CATCHING_UP
            )
        }
        if (cursor == null) {
            reset(chunk.identity(), chunk.startByteSequence(), chunk.writeByteSequence())
            if (chunk.oldestByteSequence() > 0) {
                val missing = SourceDiagnostic(
                    CHANNEL_HISTORY_MISSING,
                    "Initial retained memory starts inside an earlier stream"
                )
                batch.source.add(missing)
                input.observe(session.inputFailed(missing.code, missing.message), batch)
            }
        }
        optionsTail.beforeRead(chunk.writeByteSequence(), session)?.let { input.observe(it, batch) }
        if (chunk.status == ChannelSource.StatusEnum.DATA) {
            buffered = chunk.data()
            bufferedPosition = 0
            cursor = ChannelSource.Cursor(chunk.identity()!!, chunk.startByteSequence() + buffered.size)
        }
        readLines(batch, maxLines, maxBytes)
        val after = checkedRead(0)
        if (after.status == ChannelSource.StatusEnum.UNAVAILABLE) {
            // 已解析的批次在游标得到确认后发布，避免重读或丢失事件。
            unconfirmedBatch = batch
            return unavailable(batch.lines, batch.bytes)
        }
        return finishPoll(batch, after)
    }

    private fun finishPoll(batch: Batch, after: ChannelSource.Chunk): PollResult {
        if (after.status == ChannelSource.StatusEnum.REPLACED || after.status == ChannelSource.StatusEnum.OVERRUN) {
            batch.events.clear() // 本轮不发布来自已被替换或已知不完整来源的事件。
            batch.liveActivity = null
            reset(after.identity(), after.oldestByteSequence(), after.writeByteSequence())
            diagnostic(
                batch,
                "CHANNEL_CHANGED_DURING_POLL",
                "Source changed or overwrote unread bytes while processing"
            )
            markGap(batch)
            return result(batch, false, SourceStatusEnum.WAITING_FOR_GAME)
        }
        if (batch.diskCapacityReached) exhaustedDiskSource = cursor?.identity
        val atEnd =
            bufferedPosition == buffered.size && cursor!!.nextByteSequence() == after.writeByteSequence()
        if (awaitingCreation && batch.events.any { it is ProtocolEvent.GameCreated }) awaitingCreation = false
        val caughtUp = input.caughtUp(atEnd) && !awaitingCreation
        val status = when {
            input.waitingForGame -> SourceStatusEnum.WAITING_FOR_GAME
            caughtUp -> SourceStatusEnum.CAUGHT_UP
            !atEnd -> SourceStatusEnum.CATCHING_UP
            !input.atLineBoundary -> SourceStatusEnum.WAITING_FOR_LINE
            else -> SourceStatusEnum.WAITING_FOR_GAME
        }
        optionsTail.settle(after.writeByteSequence(), caughtUp, session)?.let { input.observe(it, batch) }
        val missing = input.historyBoundaryMissing(atEnd)
        if (reportMissingOpening && missing) {
            diagnostic(batch, CHANNEL_HISTORY_MISSING, "当前对局缺少完整的 CREATE_GAME 记录")
            reportMissingOpening = false
        }
        return result(batch, caughtUp, status, missing)
    }

    @Throws(IOException::class)
    private fun checkedRead(budget: Int): ChannelSource.Chunk {
        val chunk = Objects.requireNonNull<ChannelSource.Chunk>(source.read(cursor, budget), "source chunk")
        if (chunk.data().size > budget) throw IOException("Channel source exceeded its byte budget")
        if (chunk.status == ChannelSource.StatusEnum.DATA || chunk.status == ChannelSource.StatusEnum.EMPTY) {
            if (cursor != null && (cursor!!.identity() != chunk.identity() || cursor!!.nextByteSequence() != chunk.startByteSequence())) throw IOException(
                "Channel source returned discontinuous bytes without a loss status"
            )
            if (chunk.status == ChannelSource.StatusEnum.EMPTY && budget > 0 && chunk.startByteSequence() < chunk.writeByteSequence()) throw IOException(
                "Channel source made no progress despite available bytes"
            )
            val identity = checkNotNull(chunk.identity)
            if (currentProducer == null || identity.session == currentProducer) {
                onWritePosition?.invoke(identity, chunk.writeByteSequence)
            }
        }
        return chunk
    }

    private fun unavailable(lines: Int = 0, bytes: Int = 0): PollResult {
        refreshActivityBoundary = true
        val diagnostics = if (reportedUnavailable) emptyList() else listOf(
            SourceDiagnostic(
                "CHANNEL_UNAVAILABLE",
                if (diskLog) "暂时无法读取 Power.log" else "内存日志通道暂不可用",
            )
        )
        reportedUnavailable = true
        val snapshot = confirmedFrame.snapshot
        val frame = GameLogSession.Frame(snapshot, emptyList(), emptyList(), emptyList(), false, confirmedFrame.history)
        return PollResult(
            frame, lines, bytes, false, SourceStatusEnum.UNAVAILABLE,
            diagnostics,
            LocalPlayerResolver.resolve(snapshot, null), historyTruncated = historyTruncated,
        )
    }

    private fun reset(identity: ChannelSource.Identity?, start: Long, written: Long) {
        if (identity != exhaustedDiskSource) exhaustedDiskSource = null
        session.beginRebuild()
        awaitingCreation = currentProducer != null
        cursor = if (identity == null || currentProducer != null) null else ChannelSource.Cursor(identity, start)
        buffered = ByteArray(0)
        bufferedPosition = 0
        historyTruncated = start > 0
        if (identity != null) {
            val retainedSpectating = start > 0 && identitySource == identity && logPlayers.spectating
            logPlayers = DiskPlayerBindingTracker(initialSpectating = retainedSpectating)
            identitySource = identity
        }
        input.reset(written, truncated = start > 0)
        optionsTail.reset()
    }

    private fun markGap(batch: Batch) {
        input.waitForOpening()
        input.observe(
            session.inputFailed(
                "CHANNEL_HISTORY_GAP",
                "A complete authoritative CREATE_GAME is required after a memory gap"
            ), batch
        )
    }

    private fun readLines(batch: Batch, maxLines: Int, maxBytes: Int) {
        val start = bufferedPosition
        val firstByte = cursor!!.nextByteSequence - (buffered.size - start)
        val limit = start + minOf(maxBytes, buffered.size - start)
        try {
            batch.bytes = input.consume(buffered, start, limit, firstByte, maxLines, batch) { record, frame ->
                if (diskLog && isDiskLogCapacityFooter(record.rawLine)) batch.diskCapacityReached = true
                logPlayers.accept(record, frame)
            }
        } finally {
            bufferedPosition = start + (input.nextByteSequence - firstByte).toInt()
        }
    }

    private fun diagnostic(batch: Batch, code: String, message: String) {
        batch.source.add(SourceDiagnostic(code, message))
    }

    private fun result(batch: Batch, caughtUp: Boolean, status: SourceStatusEnum, missing: Boolean = false): PollResult {
        reportedUnavailable = false
        confirmedFrame = input.lastFrame
        val frame = input.resultFrame(batch, caughtUp)
        return PollResult(
            frame,
            batch.lines,
            batch.bytes,
            caughtUp,
            status,
            batch.source,
            logPlayers.resolve(frame.snapshot, caughtUp),
            cursor?.identity?.session,
            historyTruncated,
            missing,
            batch.liveActivity
        )
    }

    @Synchronized
    @Throws(IOException::class)
    override fun close() {
        if (closed) return
        closed = true
        input.reset()
        buffered = ByteArray(0)
        source.close()
    }

    private class Batch : PowerLogBatch() {
        var diskCapacityReached = false
        val source = ArrayList<SourceDiagnostic>()
    }
}
