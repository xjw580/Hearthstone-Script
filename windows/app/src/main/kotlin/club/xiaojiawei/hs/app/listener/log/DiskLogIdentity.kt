package club.xiaojiawei.hs.app.listener.log

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * 记录已打开文件的身份、长度和局部内容锚点；目录切换由来源生命周期管理。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class DiskLogIdentity(file: Path) {
    private val path = file.toAbsolutePath().normalize()
    private val initial = Files.readAttributes(path, BasicFileAttributes::class.java)
    private var largestSize = initial.size()
    private var head = byteArrayOf()
    private var tail = byteArrayOf()
    private var tailOffset = 0L

    init {
        FileChannel.open(path, StandardOpenOption.READ).use { capture(it, largestSize) }
    }

    fun verify() {
        val current = Files.readAttributes(path, BasicFileAttributes::class.java)
        if (!current.isRegularFile || (initial.fileKey() != null && current.fileKey() != initial.fileKey()))
            throw IOException("日志文件已被替换")
        if (current.size() < largestSize) throw IOException("日志文件已截断")
        FileChannel.open(path, StandardOpenOption.READ).use { channel ->
            if (!read(channel, 0, head.size).contentEquals(head) || !read(channel, tailOffset, tail.size).contentEquals(
                    tail
                )
            )
                throw IOException("日志内容锚点已变化")
            capture(channel, current.size())
        }
        largestSize = current.size()
    }

    private fun capture(channel: FileChannel, size: Long) {
        val count = minOf(128L, size).toInt()
        head = read(channel, 0, count)
        tailOffset = size - count
        tail = read(channel, tailOffset, count)
    }

    private fun read(channel: FileChannel, start: Long, count: Int): ByteArray {
        val bytes = ByteBuffer.allocate(count)
        while (bytes.hasRemaining()) {
            if (channel.read(bytes, start + bytes.position()) <= 0) throw IOException("读取日志锚点时文件发生变化")
        }
        return bytes.array()
    }
}
