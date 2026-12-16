package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.core.ChannelSource.Chunk
import club.xiaojiawei.hs.core.ChannelSource.Cursor
import club.xiaojiawei.hs.core.ChannelSource.Identity
import club.xiaojiawei.hs.core.ChannelSource.StatusEnum

/**
 * 按接入时的写入位置分开回放数据与实时数据。
 * @author 肖嘉威
 * @date 2026/12/2 01:17
 */
class ReplayChannelSource(private val source: ChannelSource) : ChannelSource {
    private var identity: Identity? = null
    internal var historyEnd = 0L
        private set
    var liveBytes = false
        private set

    override fun read(expected: Cursor?, maxBytes: Int): Chunk {
        var cursor = expected
        if (identity == null || cursor == null) {
            val probe = observe(source.read(cursor, 0))
            if (probe.status != StatusEnum.EMPTY || maxBytes == 0) return probe
            cursor = Cursor(checkNotNull(probe.identity), probe.startByteSequence)
        }
        val remaining = historyEnd - cursor.nextByteSequence
        val budget = if (remaining > 0) minOf(maxBytes.toLong(), remaining).toInt() else maxBytes
        val chunk = observe(source.read(cursor, budget))
        if (maxBytes > 0 && (chunk.status == StatusEnum.DATA || chunk.status == StatusEnum.EMPTY)) {
            liveBytes = chunk.startByteSequence >= historyEnd
        }
        return chunk
    }

    private fun observe(chunk: Chunk): Chunk {
        if (chunk.identity != identity || chunk.status == StatusEnum.OVERRUN || chunk.status == StatusEnum.UNAVAILABLE) {
            identity = chunk.identity
            historyEnd = chunk.writeByteSequence
            liveBytes = false
        }
        return chunk
    }

    override fun close() = source.close()
}
