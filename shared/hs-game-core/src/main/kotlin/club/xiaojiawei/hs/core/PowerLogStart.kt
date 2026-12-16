package club.xiaojiawei.hs.core

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

private val capacityFooterPattern =
    Regex("(?:[DIEW] \\d{2}:\\d{2}:\\d{2}\\.\\d+ [^\\r\\n]+? - )?Truncating log, which has reached the size limit of [1-9]\\d*KB\\s*")

fun isDiskLogCapacityFooter(line: String): Boolean =
    "Truncating log, which has reached the size limit of " in line && capacityFooterPattern.matches(line)

/**
 * 定位 Power 日志最后一局的读取起点。
 * @author 肖嘉威
 * @date 2026/11/8 01:25
 */
internal object PowerLogStart {
    internal val envelope =
        Regex("^(?:[DWEI] +[0-9:.]+ +)?(PowerTaskList|GameState)(?: +\\[[^\\[\\]\\r\\n]+])?(?: +\\([\\w.]+\\))?\\.DebugPrintPower\\(\\)\\s*-\\s*(.*)$")
    private val terminal = Regex("TAG_CHANGE Entity=(.+) tag=(?:STATE value=COMPLETE|STEP value=FINAL_GAMEOVER)\\s*")
    private val gameEntity = Regex("GameEntity EntityID=(\\d+)(?:\\s.*)?")

    fun creationReceiver(text: String): String? {
        if ("CREATE_GAME" !in text) return null
        val match = envelope.matchEntire(text.trim()) ?: return null
        val content = match.groupValues[2].trim()
        return match.groupValues[1].takeIf { content == "CREATE_GAME" || content.startsWith("CREATE_GAME ") }
    }

    data class Location(
        val offset: Long,
        val ended: Boolean,
        val spectating: Boolean,
        val missingOpening: Boolean,
        val capacityReached: Boolean,
    )

    fun locate(channel: SeekableByteChannel, boundary: Long, maxLineBytes: Int): PowerLogTailer.Startup {
        val selected = checkNotNull(locate(0, boundary, maxLineBytes) { position, size ->
            val buffer = ByteBuffer.allocate(size)
            channel.position(position)
            while (buffer.hasRemaining()) {
                val count = channel.read(buffer)
                if (count < 0) throw EOFException("File ended during Power log scan")
                if (count == 0) throw IOException("Source made no progress during Power log scan")
            }
            buffer.array()
        })
        return PowerLogTailer.Startup(selected.offset, selected.ended, selected.spectating)
    }

    /**
     * 只在同一代日志的保留区间内倒查。扫描期间来源变化时放弃本次定位。
     */
    fun locate(
        source: ChannelSource, boundary: ChannelSource.Chunk, maxLineBytes: Int,
        previous: ChannelSource.Cursor?,
    ): Location? {
        val identity = checkNotNull(boundary.identity)
        val floor = previous?.takeIf { it.identity == identity }?.nextByteSequence ?: 0L
        val oldest = maxOf(boundary.oldestByteSequence, floor)
        return locate(oldest, boundary.writeByteSequence, maxLineBytes) { position, size ->
            readBlock(source, identity, position, size)
        }
    }

    private fun readBlock(
        source: ChannelSource, identity: ChannelSource.Identity, position: Long, size: Int,
    ): ByteArray? {
        var copied = 0
        var block: ByteArray? = null
        while (copied < size) {
            val cursor = ChannelSource.Cursor(identity, position + copied)
            val chunk = source.read(cursor, size - copied)
            if (chunk.status != ChannelSource.StatusEnum.DATA || chunk.identity != identity) return null
            val data = chunk.data
            if (chunk.startByteSequence != cursor.nextByteSequence || data.size > size - copied) {
                throw IOException("Power.log 定位读取范围不一致")
            }
            if (data.size == size) return data
            if (block == null) block = ByteArray(size)
            data.copyInto(block, copied)
            copied += data.size
        }
        return block
    }

    private fun locate(
        oldest: Long, boundary: Long, maxLineBytes: Int, read: (Long, Int) -> ByteArray?,
    ): Location? {
        val scan = Scan()
        val reversed = ByteArrayOutputStream()
        var position = boundary
        var end = boundary
        var complete = false
        var right = -1
        while (position > oldest) {
            if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Power log scan interrupted")
            val size = minOf(64L * 1024, position - oldest).toInt()
            position -= size
            val bytes = read(position, size) ?: return null
            for (index in size - 1 downTo 0) {
                val value = bytes[index].toInt() and 255
                if (value == 13 && right == 10) {
                    right = value
                    continue
                }
                if (value == 10 || value == 13) {
                    val next = position + index + 1
                    if (complete && scan.accept(next, end, reversed)) return scan.location(oldest)
                    reversed.reset()
                    complete = true
                    end = next
                } else {
                    if (reversed.size() >= maxLineBytes) throw IOException("Log line exceeds $maxLineBytes bytes")
                    reversed.write(value)
                }
                right = value
            }
        }
        if (complete && reversed.size() > 0) scan.accept(oldest, end, reversed)
        return scan.location(oldest)
    }

    private class Scan {
        private var completeEnd: Long? = null
        private var start: Long? = null
        private var authoritative = false
        private var preambleLocated = false
        private var entityId: String? = null
        private val endings = mutableListOf<Pair<String, Long>>()
        private var capacityFooter = false
        private var spectator: Boolean? = null
        private var activity = false

        fun accept(position: Long, end: Long, reversed: ByteArrayOutputStream): Boolean {
            if (completeEnd == null) completeEnd = end
            val bytes = reversed.toByteArray()
            bytes.reverse()
            val text = bytes.toString(Charsets.UTF_8)
            if (spectator == null) {
                if ("End Spectator" in text) spectator = false
                else if ("Begin Spectating" in text || "Start Spectator" in text) spectator = true
            }
            if (start == null && isDiskLogCapacityFooter(text)) capacityFooter = true
            if (start == null && "CREATE_GAME" !in text && "GameEntity EntityID=" !in text &&
                "STATE value=COMPLETE" !in text && "STEP value=FINAL_GAMEOVER" !in text &&
                (activity || "TAG_CHANGE" !in text && "BLOCK_START" !in text)
            ) return false

            val match = envelope.matchEntire(text.trim())
            val power = match?.groupValues?.get(1) == "PowerTaskList"
            val content = match?.groupValues?.get(2)?.trim().orEmpty()
            val creates = content == "CREATE_GAME" || content.startsWith("CREATE_GAME ")
            if (start != null) {
                // 同局的 GameState 创建可能紧随权威创建，也可能在它之前携带换牌记录。
                if (power && (authoritative || !creates)) return true
                if (preambleLocated) return spectator != null
                if (power) authoritative = true
                start = position
                preambleLocated = creates && !power
                return false
            }
            if (creates) {
                start = position
                authoritative = power
            } else if (power) {
                terminal.matchEntire(content)?.let { endings += it.groupValues[1] to end }
                gameEntity.matchEntire(content)?.let { entityId = it.groupValues[1] }
                if (!activity) {
                    val event = PowerLogActivityEnum.observe(null, text) { entityId?.toIntOrNull() }
                    activity = event == PowerLogActivityEnum.IN_PROGRESS
                }
            }
            return false
        }

        fun location(oldest: Long): Location {
            val endedAt = if (authoritative) endings.firstOrNull { (entity, _) ->
                entity == "GameEntity" || entityId != null &&
                        (entity == entityId || entity.startsWith("[entityName=GameEntity ") &&
                                Regex("(?:^| )id=$entityId(?: |])").containsMatchIn(entity))
            }?.second else null
            val offset = when {
                endedAt != null && capacityFooter -> endedAt
                endedAt != null || start == null -> completeEnd ?: oldest
                else -> checkNotNull(start)
            }
            return Location(offset, endedAt != null, spectator == true, start == null && activity, capacityFooter)
        }
    }
}
