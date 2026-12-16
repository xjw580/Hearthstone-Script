package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.LogReader
import club.xiaojiawei.hs.app.status.ScriptStatus
import com.sun.jna.platform.win32.User32
import com.sun.jna.ptr.IntByReference
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * JNI 只读传输适配；UTF-8 日志行组装与数据丢失恢复由核心读取器负责。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class NativeMemoryChannelSource(
    private val filename: String,
    private val processId: () -> Int = ::gameProcessId,
    private val access: Access = JniAccess,
) : ChannelSource {
    interface Access {
        fun open(pid: Int, filename: String): Long
        fun read(handle: Long, identity: LongArray?, position: Long, maxBytes: Int): ByteArray
        fun close(handle: Long)
    }
    private object JniAccess : Access {
        override fun open(pid: Int, filename: String) = LogReader.nativeOpenRawChannel(pid, filename)
        override fun read(handle: Long, identity: LongArray?, position: Long, maxBytes: Int) =
            LogReader.nativeReadRaw(handle, identity, position, maxBytes)
        override fun close(handle: Long) = LogReader.nativeCloseRawChannel(handle)
    }
    private var handle = 0L
    private var pid = 0
    private var closed = false

    @Synchronized
    override fun read(expected: ChannelSource.Cursor?, maxBytes: Int): ChannelSource.Chunk {
        check(!closed) { "Memory channel is closed" }
        require(maxBytes >= 0) { "maxBytes must be nonnegative" }
        try {
            val currentPid = processId()
            if (currentPid != pid) { release(); pid = currentPid }
            if (pid <= 0) return unavailable()
            if (handle == 0L) handle = access.open(pid, filename)
            if (handle == 0L) return unavailable()
            val expectedIdentity = expected?.identity()?.let {
                val fields = it.session().split(':')
                if (fields.size != 4) throw IOException("Invalid memory session identity")
                longArrayOf(fields[2].toLong(), fields[3].toLong(), it.generation())
            }
            val packet = access.read(handle, expectedIdentity, expected?.nextByteSequence() ?: 0, maxBytes)
            val chunk = decode(packet, maxBytes)
            if (chunk.status() == ChannelSource.StatusEnum.UNAVAILABLE) release()
            return chunk
        } catch (failure: LinkageError) {
            throw IOException("Native memory log protocol is unavailable; matching DLLs are required", failure)
        } catch (failure: IllegalArgumentException) {
            throw IOException("Invalid native memory log response", failure)
        }
    }

    private fun decode(packet: ByteArray, maxBytes: Int): ChannelSource.Chunk {
        if (packet.size < HEADER_BYTES) throw IOException("Truncated native memory log response")
        val input = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        val statusNumber = input.long
        val nonceHigh = input.long
        val nonceLow = input.long
        val generation = input.long
        val oldest = input.long
        val written = input.long
        val start = input.long
        val count = input.long
        val sourcePid = input.long
        val created = input.long
        val status = ChannelSource.StatusEnum.values().getOrNull(statusNumber.toInt())
        if (statusNumber < 0 || statusNumber > 4 || status == null || count < 0 || count > maxBytes
            || count != (packet.size - HEADER_BYTES).toLong()) throw IOException("Invalid native memory log header")
        if (status == ChannelSource.StatusEnum.UNAVAILABLE) {
            if (count != 0L) throw IOException("Unavailable channel contains payload")
            return unavailable()
        }
        if (sourcePid != pid.toLong() || created <= 0) throw IOException("Memory log producer identity differs from requested process")
        val identity = ChannelSource.Identity("$sourcePid:$created:$nonceHigh:$nonceLow", generation)
        return ChannelSource.Chunk(status, identity, oldest, written, start, packet.copyOfRange(HEADER_BYTES, packet.size))
    }

    private fun unavailable() = ChannelSource.Chunk(ChannelSource.StatusEnum.UNAVAILABLE, null, 0, 0, 0, byteArrayOf())
    private fun release() {
        val owned = handle
        handle = 0
        if (owned != 0L) access.close(owned)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        release()
    }
    internal companion object {
        private const val HEADER_BYTES = 80

        fun gameProcessId(): Int {
            ScriptStatus.gameHWND?.let { window ->
                val owner = IntByReference()
                if (User32.INSTANCE.GetWindowThreadProcessId(window, owner) != 0) return owner.value
            }
            val pid = CSystemDll.INSTANCE.findProcessId(GAME_PROGRAM_NAME, true)
            return if (pid in 1..Int.MAX_VALUE.toLong()) pid.toInt() else 0
        }
    }
}
