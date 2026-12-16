package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.core.ChannelSource.*
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.*
import java.util.concurrent.atomic.AtomicLong

/**
 * 按绝对字节游标读取当前炉石日志目录中的文件。
 * @author 肖嘉威
 * @date 2026/12/2 09:35
 */
internal class DiskLogChannelSource(
    private val currentPath: () -> Path?,
    private val verifyOwner: Boolean = false,
) {
    private class LogFile(val path: Path, val owner: GameLogOwner?) {
        val identity = Identity(producerId(path.parent), generations.incrementAndGet())
        val content = DiskLogIdentity(path)

        fun unchanged(): Boolean = try {
            content.verify()
            true
        } catch (_: IOException) {
            false
        }
    }

    private var previous: LogFile? = null

    /**
     * 离场时关闭文件句柄，下一局仅在文件身份、长度和内容锚点均连续时复用日志代次。
     */
    fun open(): ChannelSource = object : ChannelSource {
        private var file: LogFile? = null
        private var handle: FileChannel? = null

        override fun read(expected: Cursor?, maxBytes: Int): Chunk {
            require(maxBytes >= 0)
            val path = currentPath() ?: return unavailable()
            val owner = if (verifyOwner) GameLogOwner.currentGame() ?: return unavailable() else null
            return try {
                val selected = previous?.takeIf { it.path == path && it.owner == owner && it.unchanged() }
                    ?: run {
                        if (!Files.isRegularFile(path)) return unavailable()
                        val opened = LogFile(path, owner)
                        if (owner != null && !owner.holds(path)) return unavailable()
                        previous = opened
                        opened
                    }
                if (file !== selected) {
                    close()
                    handle = FileChannel.open(path, StandardOpenOption.READ)
                    file = selected
                }
                readBlock(checkNotNull(handle), selected, expected, maxBytes)
            } catch (_: IOException) {
                unavailable()
            }
        }

        private fun unavailable(): Chunk {
            close()
            return Chunk(StatusEnum.UNAVAILABLE, null, 0, 0, 0, byteArrayOf())
        }

        override fun close() {
            file = null
            handle?.close()
            handle = null
        }
    }

    private fun readBlock(channel: FileChannel, file: LogFile, expected: Cursor?, maxBytes: Int): Chunk {
        val id = file.identity
        val length = channel.size()
        if (expected != null && expected.identity != id) {
            return Chunk(StatusEnum.REPLACED, id, 0, length, 0, byteArrayOf())
        }
        val offset = expected?.nextByteSequence ?: 0L
        if (offset > length) throw IOException("磁盘日志游标超出文件长度")
        val count = minOf(length - offset, maxBytes.toLong(), MAX_BYTES).toInt()
        if (count == 0) return Chunk(StatusEnum.EMPTY, id, 0, length, offset, byteArrayOf())
        val bytes = ByteBuffer.allocate(count)
        while (bytes.hasRemaining()) {
            if (channel.read(bytes, offset + bytes.position()) <= 0) throw IOException("读取磁盘日志时文件发生变化")
        }
        file.content.verify()
        return Chunk(StatusEnum.DATA, id, 0, length, offset, bytes.array())
    }

    companion object {
        private const val MAX_BYTES = 64L * 1024
        private val generations = AtomicLong()

        fun producerId(directory: Path): String =
            directory.toAbsolutePath().normalize().toString().lowercase(Locale.ROOT)
    }
}
