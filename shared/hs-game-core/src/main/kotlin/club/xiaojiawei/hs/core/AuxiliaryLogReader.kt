package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.core.ChannelSource.Cursor
import club.xiaojiawei.hs.core.ChannelSource.StatusEnum
import java.io.IOException

/**
 * 从同一日志来源发布已核对游标的完整行。
 * @author 肖嘉威
 * @date 2026/12/2 01:26
 */
class AuxiliaryLogReader(
    private val channelName: String,
    source: ChannelSource,
    private val invalidated: () -> Unit,
) : AutoCloseable {
    data class Read(val producer: String?, val caughtUp: Boolean)

    private val source = ReplayChannelSource(source)
    private val lines = IncrementalLogLines(channelName)
    private var cursor: Cursor? = null

    /**
     * 发布完整行，live 表示该行在接入后才完成。
     */
    @Throws(IOException::class)
    fun poll(maxBytes: Int = 64 * 1024, accept: (line: String, end: Long, live: Boolean) -> Unit): Read {
        require(maxBytes > 0)
        val expected = cursor
        val chunk = source.read(expected, maxBytes)
        if (chunk.status != StatusEnum.EMPTY && chunk.status != StatusEnum.DATA) return reset(chunk)

        val identity = checkNotNull(chunk.identity)
        val data = chunk.data
        if (expected != null && (expected.identity != identity || expected.nextByteSequence != chunk.startByteSequence) ||
            data.size > maxBytes || data.isEmpty() && chunk.startByteSequence < chunk.writeByteSequence
        ) throw IOException("$channelName 字节游标不一致")

        val next = Cursor(identity, chunk.startByteSequence + data.size)
        val check = source.read(next, 0)
        when (check.status) {
            StatusEnum.UNAVAILABLE, StatusEnum.OVERRUN, StatusEnum.REPLACED -> return reset(check)
            else -> if (check.status != StatusEnum.EMPTY || check.identity != identity ||
                check.startByteSequence != next.nextByteSequence
            ) throw IOException("$channelName 探测的字节游标不一致")
        }

        if (expected == null && chunk.startByteSequence > 0) lines.resumeAfterHistoryLoss(null)
        var position = chunk.startByteSequence
        for (value in data) {
            val line = lines.accept(value, ++position) ?: continue
            line.text?.let { accept(it, line.endByteSequence, line.endByteSequence > source.historyEnd) }
        }
        cursor = next
        return Read(identity.session, position == check.writeByteSequence && lines.atLineBoundary)
    }

    private fun reset(chunk: ChannelSource.Chunk): Read {
        if (cursor != null) invalidated()
        cursor = chunk.identity?.let { Cursor(it, chunk.oldestByteSequence) }
        lines.reset()
        if (chunk.oldestByteSequence > 0) lines.resumeAfterHistoryLoss(null)
        return Read(chunk.identity?.session, false)
    }

    override fun close() = source.close()
}
