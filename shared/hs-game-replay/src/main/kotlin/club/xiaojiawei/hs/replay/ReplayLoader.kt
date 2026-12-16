package club.xiaojiawei.hs.replay

import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.ChoiceVisibilityEnum
import club.xiaojiawei.hs.log.LogRecord
import club.xiaojiawei.hs.log.ProtocolEvent
import java.io.InterruptedIOException
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalTime

/**
 * 将有限 Power.log 录制转换为按协议边界分组的展示快照。
 * @author 肖嘉威
 * @date 2026/11/7 11:56
 */
object ReplayLoader {
    /**
     * 扫描创建记录定位对局，不重建实体或生成回放快照。
     */
    fun scan(path: Path): List<ReplayGameSource> {
        val games = mutableListOf<ReplayGameSource>()
        val envelope =
            Regex("^(?:[DWEI] +([0-9:.]+) +)?(PowerTaskList|GameState)(?: +\\[[^\\[\\]\\r\\n]+])?(?: +\\([\\w.]+\\))?\\.DebugPrintPower\\(\\)\\s*-\\s*(.*)$")
        var pendingStart: Pair<Long, Long>? = null
        var authoritativeCreationOpen = false
        var offset = 0L
        var lineStart = 0L
        var lineNumber = 1L
        var afterCr = false
        val line = ByteArrayOutputStream()
        fun accept() {
            val text = line.toString(Charsets.UTF_8)
            line.reset()
            if (!text.contains("DebugPrintPower()")) return
            val match = envelope.matchEntire(text.trim()) ?: return
            val content = match.groupValues[3].trim()
            val creates = content == "CREATE_GAME" || content.startsWith("CREATE_GAME ")
            if (match.groupValues[2] == "GameState") {
                if (creates && !authoritativeCreationOpen) pendingStart = lineStart to lineNumber
            } else if (creates) {
                val start = if (games.isEmpty()) 0L to 1L else pendingStart ?: (lineStart to lineNumber)
                if (games.isNotEmpty()) games[games.lastIndex] = games.last().copy(endOffset = start.first, completeTail = true)
                games += ReplayGameSource(path, games.size + 1, start.first, 0, start.second, true, match.groupValues[1].substringBefore('.'))
                authoritativeCreationOpen = pendingStart == null
                pendingStart = null
            } else authoritativeCreationOpen = false
        }
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)
            var count = input.read(buffer)
            while (count >= 0) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("回放扫描已取消")
                var segment = 0
                for (index in 0 until count) {
                    val value = buffer[index].toInt()
                    offset++
                    if (afterCr && value == 10) {
                        segment = index + 1
                        lineStart = offset
                        afterCr = false
                        continue
                    }
                    afterCr = false
                    if (value == 10 || value == 13) {
                        line.write(buffer, segment, index - segment)
                        accept()
                        lineNumber++
                        lineStart = offset
                        segment = index + 1
                        afterCr = value == 13
                    }
                }
                line.write(buffer, segment, count - segment)
                count = input.read(buffer)
            }
        }
        if (games.isNotEmpty()) games[games.lastIndex] = games.last().copy(endOffset = offset, completeTail = line.size() == 0)
        return games
    }

    /**
     * 仅解析索引指定的对局范围；扫描之后追加的日志不计入本次回放。
     */
    fun load(source: ReplayGameSource, sessionId: String = "replay"): ReplayGame {
        Files.newByteChannel(source.path).use { channel ->
            if (channel.size() < source.endOffset) throw IOException("日志已截断，请重新导入")
            channel.position(source.startOffset)
            val input = Channels.newInputStream(channel)
            val bounded = object : InputStream() {
                override fun read(): Int = if (channel.position() >= source.endOffset) -1 else input.read()
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    val remaining = source.endOffset - channel.position()
                    return if (remaining <= 0) -1 else input.read(bytes, offset, minOf(length.toLong(), remaining).toInt())
                }
            }
            return parse(bounded.bufferedReader(), sessionId, source.completeTail, source.firstLine, source.number)
                .games.single()
        }
    }

    fun load(path: Path, sessionId: String = "replay"): ReplayTimeline {
        val size = Files.size(path)
        val completeTail = size == 0L || Files.newByteChannel(path).use {
            val byte = ByteBuffer.allocate(1)
            it.position(size - 1)
            it.read(byte)
            byte.array()[0] in byteArrayOf(10, 13)
        }
        return Files.newBufferedReader(path).use { reader ->
            parse(reader, sessionId, completeTail, changed = { Files.size(path) != size })
        }
    }

    private fun parse(reader: BufferedReader, sessionId: String, completeTail: Boolean,
                      firstLine: Long = 1, firstNumber: Int = 1, changed: () -> Boolean = { false }): ReplayTimeline {
        val session = GameLogSession(sessionId)
        val games = mutableListOf<ReplayGame>()
        var frames = mutableListOf<ReplayFrame>()
        val events = mutableListOf<ProtocolEvent>()
        val diagnostics = mutableListOf<String>()
        var previous: GameLogSession.Frame? = null
        var sequence = firstLine - 1
        var time = 0L
        var previousClock: Long? = null
        var depth = 0

        fun flush(frame: GameLogSession.Frame, line: Long, timestamp: Long) {
            if (events.isEmpty() && diagnostics.isEmpty() && frames.lastOrNull()?.snapshot == frame.snapshot) return
            frames += ReplayFrame(line, timestamp, frame.snapshot, events, diagnostics)
            events.clear()
            diagnostics.clear()
        }

        fun accept(frame: GameLogSession.Frame) {
            if (frame.events.any { it is ProtocolEvent.GameCreated }) {
                previous?.let { old ->
                    if (old.snapshot.entities.isNotEmpty()) {
                        flush(old, sequence - 1, time)
                        if (frames.isNotEmpty()) games += ReplayGame(games.size + firstNumber, frames)
                    }
                }
                frames = mutableListOf()
                events.clear()
                diagnostics.clear()
                depth = 0
            }
            events += frame.events
            diagnostics += frame.parseDiagnostics.map { it.code }
            diagnostics += frame.stateDiagnostics.map { it.code }
            frame.events.forEach {
                when (it) {
                    is ProtocolEvent.TimelineResetObserved -> if (it.marker == ProtocolEvent.ResetMarkerEnum.GAME_RESET_BLOCK) depth =
                        0

                    is ProtocolEvent.BlockStarted -> depth++
                    is ProtocolEvent.BlockEnded -> depth = (depth - 1).coerceAtLeast(0)
                    else -> Unit
                }
            }
            val boundary = frame.events.any {
                it is ProtocolEvent.GameCreated || it is ProtocolEvent.TaskListEnded ||
                    it is ProtocolEvent.ChoicesOffered || it is ProtocolEvent.EntitiesChosen ||
                    it is ProtocolEvent.ChoiceVisibilityChanged ||
                    it is ProtocolEvent.TimelineResetObserved ||
                    (it is ProtocolEvent.BlockEnded && depth == 0) ||
                    (it is ProtocolEvent.TagChanged && it.tag in setOf("TURN", "CURRENT_PLAYER", "PLAYSTATE",
                        "BACON_IN_COMBAT_PHASE", "BACON_CURRENT_COMBAT_PLAYER_ID", "NEXT_OPPONENT_PLAYER_ID"))
            }
            val choiceChanged = previous?.let { old ->
                frame.snapshot.choices != old.snapshot.choices || frame.snapshot.choices.values.any { choice ->
                    choice.status == ChoiceStatusEnum.OFFERED && choice.metadata.visibility == ChoiceVisibilityEnum.SHOWN &&
                        choice.offeredEntityIds.any { id ->
                            val current = frame.snapshot.entities[id]
                            val before = old.snapshot.entities[id]
                            current?.cardId != before?.cardId || current?.name != before?.name || current?.tags != before?.tags
                        }
                }
            } == true
            if (boundary || choiceChanged) flush(frame, sequence, time)
            previous = frame
        }

        run {
            var line = reader.readLine()
            while (line != null) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("回放加载已取消")
                val next = reader.readLine()
                if (next == null && !completeTail) {
                    accept(session.inputFailed("PARTIAL_FILE_LINE", "Recording ends inside a line"))
                    break
                }
                val clock = line.split(' ', limit = 3).getOrNull(1)?.let {
                    runCatching { LocalTime.parse(it).toNanoOfDay() / 1_000_000 }.getOrNull()
                }
                if (clock != null) {
                    previousClock?.let { old ->
                        var delta = clock - old
                        if (delta < -43_200_000) delta += 86_400_000
                        time += delta.coerceAtLeast(0)
                    }
                    previousClock = clock
                }
                accept(session.accept(LogRecord("Power", ++sequence, line)))
                line = next
            }
        }
        if (changed()) accept(session.inputFailed("FILE_CHANGED_DURING_REPLAY", "Recording changed while loading"))
        val last = session.finish()
        accept(last)
        if (sequence > 0 || diagnostics.isNotEmpty()) flush(last, sequence, time)
        if (frames.isNotEmpty()) games += ReplayGame(games.size + firstNumber, frames)
        return ReplayTimeline(games, sequence - firstLine + 1)
    }
}
