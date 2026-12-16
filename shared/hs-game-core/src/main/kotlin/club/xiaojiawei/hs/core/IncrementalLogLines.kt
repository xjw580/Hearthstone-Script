package club.xiaojiawei.hs.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * 按绝对字节位置拆分辅助日志，保留跨块的 UTF-8 内容和未完成的行尾。
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class IncrementalLogLines(private val channelName: String) {
    data class Boundary(val text: String?, val endByteSequence: Long)

    private val line = ByteArrayOutputStream()
    private var pendingCarriageReturn = false
    private var discardFragment = false
    private var skipLeadingLf = false

    val atLineBoundary: Boolean
        get() = line.size() == 0 && !pendingCarriageReturn && !discardFragment && !skipLeadingLf

    /**
     * 接收一个字节。行尾位置包含换行符，跳过的行尾没有文本。
     * 遇到单独的 CR 时，下一字节用来确定上一行的结束位置。
     */
    fun accept(value: Byte, endByteSequence: Long): Boundary? {
        if (skipLeadingLf) {
            skipLeadingLf = false
            if (value == LF) return Boundary(null, endByteSequence)
        }
        val previous = if (pendingCarriageReturn) {
            pendingCarriageReturn = false
            if (value == LF) return complete(endByteSequence)
            complete(endByteSequence - 1)
        } else {
            null
        }
        when (value) {
            LF -> return complete(endByteSequence)
            CR -> pendingCarriageReturn = true
            else -> if (!discardFragment) {
                if (line.size() >= MAX_LINE_BYTES) throw IOException("$channelName 单行超过上限")
                line.write(value.toInt())
            }
        }
        return previous
    }

    fun reset() {
        line.reset()
        pendingCarriageReturn = false
        discardFragment = false
        skipLeadingLf = false
    }

    fun resumeAfterHistoryLoss(lastRetainedByte: Byte?) {
        reset()
        discardFragment = lastRetainedByte != LF && lastRetainedByte != CR
        skipLeadingLf = lastRetainedByte == CR
    }

    private fun complete(endByteSequence: Long): Boundary {
        val text = if (discardFragment) {
            discardFragment = false
            null
        } else {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(line.toByteArray())).toString()
        }
        line.reset()
        return Boundary(text, endByteSequence)
    }

    private companion object {
        const val MAX_LINE_BYTES = 256 * 1024
        const val CR: Byte = 13
        const val LF: Byte = 10
    }
}
