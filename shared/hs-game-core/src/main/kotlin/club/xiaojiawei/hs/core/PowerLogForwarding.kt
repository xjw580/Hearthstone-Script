package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.core.ChannelSource.Chunk
import club.xiaojiawei.hs.core.ChannelSource.Cursor
import club.xiaojiawei.hs.core.ChannelSource.Identity
import club.xiaojiawei.hs.core.ChannelSource.StatusEnum
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * 在手机与桌面之间传递对局日志的读取游标和字节块。
 * @author 肖嘉威
 * @date 2026/12/1 12:24
 */
object PowerLogForwarding {
    const val SOCKET_NAME = "club.xiaojiawei.hs.android.powerlog"
    private const val MAX_BYTES = 64 * 1024

    fun read(input: DataInputStream, output: DataOutputStream, cursor: Cursor?, maxBytes: Int): Chunk {
        val limit = maxBytes.coerceAtMost(MAX_BYTES)
        output.writeInt(limit)
        output.writeIdentity(cursor?.identity)
        if (cursor != null) output.writeLong(cursor.nextByteSequence)
        output.flush()
        val status = StatusEnum.valueOf(input.readUTF())
        val identity = input.readIdentity()
        val oldest = input.readLong()
        val written = input.readLong()
        val start = input.readLong()
        val count = input.readInt()
        require(count in 0..limit) { "手机返回的日志块长度无效" }
        val bytes = ByteArray(count)
        input.readFully(bytes)
        return Chunk(status, identity, oldest, written, start, bytes)
    }

    fun serve(input: DataInputStream, output: DataOutputStream, source: ChannelSource) {
        while (true) {
            val limit = input.readInt()
            require(limit in 0..MAX_BYTES) { "日志读取长度无效" }
            val cursor = input.readIdentity()?.let { Cursor(it, input.readLong()) }
            val chunk = source.read(cursor, limit)
            output.writeUTF(chunk.status.name)
            output.writeIdentity(chunk.identity)
            output.writeLong(chunk.oldestByteSequence)
            output.writeLong(chunk.writeByteSequence)
            output.writeLong(chunk.startByteSequence)
            val bytes = chunk.data
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }
    }

    private fun DataOutputStream.writeIdentity(identity: Identity?) {
        writeBoolean(identity != null)
        if (identity != null) {
            writeUTF(identity.session)
            writeLong(identity.generation)
        }
    }

    private fun DataInputStream.readIdentity(): Identity? =
        if (readBoolean()) Identity(readUTF(), readLong()) else null
}
