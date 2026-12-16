package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.interfaces.LogFile
import club.xiaojiawei.hs.core.IncrementalLogLines
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction

/**
 * 磁盘日志
 * 增量读取 UTF-8 日志。仅返回完整行，未写完的字节保留到下次读取。
 * [getPosition] 返回最后一条完整行之后的字节位置，可用于 [seek] 回放。
 * 支持 LF、CRLF，以及后面已经出现下一字符的独立 CR；文件末尾的 CR 等待后续写入。
 * 实例的读取、定位和关闭应由同一消费者串行调用。
 *
 * @author 肖嘉威
 * @date 2025/9/11 16:43
 */
class DiskLogFile(val filepath: String) : LogFile {

    private val identity = DiskLogIdentity(Path.of(filepath))
    private val innerFile = FileChannel.open(Path.of(filepath), StandardOpenOption.READ)
    private val buffer = ByteArray(8192)
    private var bufferPos = 0
    private var bufferLimit = 0
    private val lines = IncrementalLogLines(filepath)
    private var consumed = 0L
    private var position = 0L

    private fun readByte(): Int {
        if (bufferPos == bufferLimit) {
            bufferPos = 0
            bufferLimit = innerFile.read(ByteBuffer.wrap(buffer)).coerceAtLeast(0)
            if (bufferLimit == 0) return -1
        }
        return buffer[bufferPos++].toInt() and 0xff
    }

    override fun readLine(): String? {
        identity.verify()
        while (true) {
            val next = readByte()
            if (next == -1) return null

            val boundary = lines.accept(next.toByte(), ++consumed) ?: continue
            identity.verify()
            position = boundary.endByteSequence
            return boundary.text
        }
    }

    override fun seek(position: Long) {
        identity.verify()
        val newPosition = position.coerceIn(0, innerFile.size())
        innerFile.position(newPosition)
        bufferPos = 0
        bufferLimit = 0
        lines.reset()
        consumed = newPosition
        this.position = newPosition
    }

    /**
     * 从末尾按块查找符合条件的完整行并定位到行首；未找到时从文件头读取。
     */
    internal fun seekLastLine(matches: (String) -> Boolean) {
        identity.verify()
        val boundary = innerFile.size()
        val chunk = ByteBuffer.allocate(8192)
        val reversed = ByteArrayOutputStream()
        var offset = boundary
        var complete = false
        var right = -1
        fun matchesLine(): Boolean {
            val bytes = reversed.toByteArray().reversedArray()
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            return matches(text)
        }
        while (offset > 0) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("日志定位已中断")
            val size = minOf(chunk.capacity().toLong(), offset).toInt()
            offset -= size
            chunk.clear().limit(size)
            while (chunk.hasRemaining()) {
                val count = innerFile.read(chunk, offset + chunk.position())
                if (count <= 0) throw IOException("日志定位时无法读取完整数据块")
            }
            for (index in size - 1 downTo 0) {
                val value = chunk[index].toInt() and 255
                if (value == 13 && (right == 10 || offset + index == boundary - 1)) {
                    right = value
                    continue
                }
                if (value == 10 || value == 13) {
                    if (complete && matchesLine()) {
                        seek(offset + index + 1)
                        return
                    }
                    reversed.reset()
                    complete = true
                } else {
                    if (reversed.size() >= 256 * 1024) throw IOException("日志单行超过上限")
                    reversed.write(value)
                }
                right = value
            }
        }
        // 文件头本身也是行边界，仍校验该完整行。
        if (complete) matchesLine()
        seek(0)
    }

    override fun readLines(maxLines: Int): List<String> {
        require(maxLines >= 0) { "maxLines 不能为负数" }
        val lines = mutableListOf<String>()
        while (lines.size < maxLines) {
            lines.add(readLine() ?: break)
        }
        return lines
    }


    override fun readAll(): List<String> = readLines(Int.MAX_VALUE)

    override fun getPosition(): Long = position

    override fun reset() = seek(0)

    override fun length(): Long = innerFile.size()

    override fun path(): String = filepath

    override fun close() = innerFile.close()

}
