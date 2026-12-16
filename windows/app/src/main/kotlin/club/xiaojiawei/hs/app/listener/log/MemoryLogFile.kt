package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.interfaces.LogFile
import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.core.IncrementalLogLines
import java.io.IOException

/**
 * 内存日志
 * @author 肖嘉威
 * @date 2026/11/15 22:40
 */

open class MemoryLogGapException(message: String) : IOException(message)
class MemoryChannelUnavailableException(message: String) : MemoryLogGapException(message)
internal class MemoryLogReplacedException(message: String) : MemoryLogGapException(message)

class MemoryLogFile(val filename: String, private val source: ChannelSource = NativeMemoryChannelSource(filename)) :
    LogFile {
    private var identity: ChannelSource.Identity
    internal val producerSession: String get() = identity.session()
    internal val producer: GameLogOwner? get() = GameLogOwner.fromSession(producerSession)
    private var fetched = 0L
    private var consumed = 0L
    private var position = 0L
    private var buffer = byteArrayOf()
    private var offset = 0
    private val lines = IncrementalLogLines(filename)
    private var closed = false

    val historyLost: Boolean

    init {
        try {
            val first = source.read(null, 0)
            if (first.status() == ChannelSource.StatusEnum.UNAVAILABLE) throw MemoryChannelUnavailableException("$filename 通道尚未创建")
            identity = first.identity() ?: throw IOException("内存日志缺少会话身份")
            historyLost = first.oldestByteSequence() > 0
            fetched = if (historyLost) first.writeByteSequence() else 0
            consumed = fetched
            position = fetched
            if (historyLost && fetched > 0) {
                val anchor = source.read(ChannelSource.Cursor(identity, fetched - 1), 1)
                validate(anchor, fetched - 1)
                lines.resumeAfterHistoryLoss(anchor.data().lastOrNull())
            }
        } catch (failure: Throwable) {
            source.close()
            throw failure
        }
    }

    private fun checkOpen() {
        check(!closed) { "$filename 已关闭" }
    }

    private fun validate(chunk: ChannelSource.Chunk, expected: Long = fetched) {
        when (chunk.status()) {
            ChannelSource.StatusEnum.UNAVAILABLE -> throw MemoryChannelUnavailableException("$filename 通道已消失")
            ChannelSource.StatusEnum.OVERRUN -> throw MemoryLogGapException("$filename 未读日志已被覆盖")
            ChannelSource.StatusEnum.REPLACED -> throw MemoryLogReplacedException("$filename 会话已更换")
            else -> Unit
        }
        if (chunk.identity() != identity || chunk.startByteSequence() != expected || chunk.oldestByteSequence() > expected)
            throw MemoryLogGapException("$filename 字节范围或会话不连续")
    }

    private fun probe(): ChannelSource.Chunk {
        checkOpen()
        return source.read(ChannelSource.Cursor(identity, fetched), 0).also { validate(it) }
    }

    @Synchronized
    internal fun verifySession() {
        probe()
    }

    @Synchronized
    override fun readLine(): String? {
        probe()
        while (true) {
            if (offset == buffer.size) {
                val chunk = source.read(ChannelSource.Cursor(identity, fetched), 8192)
                validate(chunk)
                buffer = chunk.data()
                offset = 0
                if (buffer.isEmpty()) return null
                fetched += buffer.size
            }
            val boundary = lines.accept(buffer[offset++], ++consumed) ?: continue
            val text = boundary.text
            if (text != null) probe() // Do not publish cached old-generation lines after a source change.
            position = boundary.endByteSequence
            if (text != null) return text
        }
    }

    @Synchronized
    override fun readLines(maxLines: Int): List<String> {
        require(maxLines >= 0)
        return buildList { repeat(maxLines) { add(readLine() ?: return@buildList) } }
    }

    override fun readAll() = readLines(Int.MAX_VALUE)

    @Synchronized
    override fun getPosition(): Long = position

    @Synchronized
    override fun length(): Long = probe().writeByteSequence()

    @Synchronized
    fun available(): Long = length() - position
    fun hasNewData() = available() > 0
    fun skip(lines: Int) = readLines(lines).size

    @Synchronized
    override fun seek(position: Long) {
        val state = probe()
        if (position !in state.oldestByteSequence()..state.writeByteSequence()) throw MemoryLogGapException("$filename 定位超出保留范围")
        fetched = position
        consumed = position
        this.position = position
        buffer = byteArrayOf()
        offset = 0
        lines.reset()
    }

    override fun reset() = seek(0)
    override fun path() = filename

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        source.close()
    }
}
