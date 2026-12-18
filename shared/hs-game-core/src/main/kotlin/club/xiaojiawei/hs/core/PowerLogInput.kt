package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.log.LogRecord
import club.xiaojiawei.hs.log.ParseDiagnostic
import club.xiaojiawei.hs.log.ProtocolEvent
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * 按完整 Power 日志行重建对局，记录接入后的活动和开局边界。
 * @author 肖嘉威
 * @date 2026/12/2 09:37
 */
internal class PowerLogInput(private val session: GameLogSession, private val maxLineBytes: Int) {
    private val line = ByteArrayOutputStream()
    private val decoder = StandardCharsets.UTF_8.newDecoder()
    private var sequence = 0L
    private var skipLf = false
    private var discardFragment = false
    private var preamble = false
    private var sawOpening = false
    private var activityBeforeOpening: PowerLogActivityEnum? = null

    var attachedAt = 0L
    var waitingForGame = false
        private set
    var nextByteSequence = 0L
        private set
    var lastFrame = emptyFrame()
        private set

    init {
        require(maxLineBytes > 0) { "maxLineBytes must be positive" }
    }

    val atLineBoundary get() = line.size() == 0 && !discardFragment

    fun reset(written: Long = 0, truncated: Boolean = false, ended: Boolean = false) {
        attachedAt = written
        discardFragment = truncated
        waitingForGame = truncated
        sawOpening = ended
        activityBeforeOpening = null
        preamble = false
        sequence = 0
        skipLf = false
        line.reset()
        lastFrame = emptyFrame()
    }

    fun waitForOpening() {
        waitingForGame = true
    }

    fun caughtUp(atEnd: Boolean) = atEnd && atLineBoundary && !waitingForGame

    fun historyBoundaryMissing(atEnd: Boolean): Boolean {
        if (!atEnd || !atLineBoundary) return false
        return if (waitingForGame) !preamble
        else !sawOpening && activityBeforeOpening == PowerLogActivityEnum.IN_PROGRESS
    }

    /**
     * 在行数预算内消费一个字节块。返回消耗的字节数，CR 后的 LF 可以跨块到达。
     */
    fun consume(
        data: ByteArray, start: Int, limit: Int, startByteSequence: Long, maxLines: Int, batch: PowerLogBatch,
        onRecord: ((LogRecord, GameLogSession.Frame) -> Unit)?,
    ): Int {
        var index = start
        nextByteSequence = startByteSequence
        while (index < limit && batch.lines < maxLines) {
            if (skipLf) {
                skipLf = false
                if (data[index] == LF) {
                    index++
                    nextByteSequence++
                    continue
                }
            }
            val from = index
            var ascii = true
            while (index < limit && data[index] != CR && data[index] != LF) {
                if (data[index] < 0) ascii = false
                index++
            }
            val length = index - from
            val prefix = line.size()
            val lineStart = nextByteSequence - prefix
            nextByteSequence += length
            if (!discardFragment && length > maxLineBytes - prefix) throw IOException("Log line exceeds $maxLineBytes bytes")
            if (index == limit) {
                if (!discardFragment) line.write(data, from, length)
                break
            }
            skipLf = data[index++] == CR
            nextByteSequence++
            batch.lines++
            if (discardFragment) {
                discardFragment = false
                continue
            }
            val text = when {
                prefix > 0 -> {
                    line.write(data, from, length)
                    val bytes = line.toByteArray()
                    line.reset()
                    decoder.decode(ByteBuffer.wrap(bytes)).toString()
                }

                ascii -> String(data, from, length, StandardCharsets.US_ASCII)
                else -> decoder.decode(ByteBuffer.wrap(data, from, length)).toString()
            }
            accept(text, lineStart, batch, onRecord)
        }
        return index - start
    }

    private fun accept(
        text: String, lineStart: Long, batch: PowerLogBatch, onRecord: ((LogRecord, GameLogSession.Frame) -> Unit)?,
    ) {
        val record = LogRecord("Power", ++sequence, text)
        if (!sawOpening || waitingForGame) {
            when (PowerLogStart.creationReceiver(text)) {
                "GameState" -> {
                    sawOpening = true
                    preamble = waitingForGame
                }

                "PowerTaskList" -> {
                    sawOpening = true
                    preamble = false
                    waitingForGame = false
                }
            }
        }
        val frame = if (!waitingForGame || preamble) session.accept(record) else lastFrame
        if (!sawOpening) {
            activityBeforeOpening =
                PowerLogActivityEnum.observe(activityBeforeOpening, text) { frame.snapshot.gameEntity?.id }
        }
        if (lineStart >= attachedAt) {
            batch.liveActivity =
                PowerLogActivityEnum.observe(batch.liveActivity, text) { frame.snapshot.gameEntity?.id }
        }
        if (!waitingForGame) observe(frame, batch)
        onRecord?.invoke(record, frame)
    }

    fun observe(frame: GameLogSession.Frame, batch: PowerLogBatch) {
        lastFrame = frame
        batch.events.addAll(frame.events)
        batch.parse.addAll(frame.parseDiagnostics)
        batch.state.addAll(frame.stateDiagnostics)
    }

    fun resultFrame(batch: PowerLogBatch, caughtUp: Boolean) = GameLogSession.Frame(
        lastFrame.snapshot,
        batch.events,
        batch.parse,
        batch.state,
        caughtUp && lastFrame.decisionReady,
        lastFrame.history,
        lastFrame.mulliganWaitReason,
    )

    private fun emptyFrame() = GameLogSession.Frame(session.snapshot(), emptyList(), emptyList(), emptyList(), false)

    private companion object {
        const val CR: Byte = 13
        const val LF: Byte = 10
    }
}

internal open class PowerLogBatch {
    var lines = 0
    var bytes = 0
    var liveActivity: PowerLogActivityEnum? = null
    val events = ArrayList<ProtocolEvent>()
    val parse = ArrayList<ParseDiagnostic>()
    val state = ArrayList<StateDiagnostic>()
}
