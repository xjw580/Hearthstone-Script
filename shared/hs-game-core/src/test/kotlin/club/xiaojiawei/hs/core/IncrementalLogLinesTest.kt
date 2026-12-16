package club.xiaojiawei.hs.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.nio.charset.MalformedInputException

/**
 * 验证字节分块、换行及日志断点恢复
 * @author 肖嘉威
 * @date 2026/12/15 23:59
 */
class IncrementalLogLinesTest {
    private val lines = IncrementalLogLines("Power")
    private var offset = 0L

    private fun feed(text: String) = text.toByteArray().asIterable().mapNotNull { lines.accept(it, ++offset) }

    @Test
    fun countsUtf8AndMixedTerminatorsByByte() {
        assertTrue(feed("一\r").isEmpty())
        assertFalse(lines.atLineBoundary)
        val result = feed("\n二\r三\n\n")
        assertEquals(listOf("一", "二", "三", ""), result.map { it.text })
        assertEquals(listOf(5L, 9L, 13L, 14L), result.map { it.endByteSequence })
        assertTrue(lines.atLineBoundary)
    }

    @ParameterizedTest
    @ValueSource(strings = ["\r", "\n", "x", ""])
    fun resumesAfterHistoryLoss(last: String) {
        feed("old")
        lines.resumeAfterHistoryLoss(last.firstOrNull()?.code?.toByte())
        val expected = when (last) {
            "\n" -> listOf("", "new")
            else -> listOf(null, "new")
        }
        assertEquals(expected, feed("\nnew\n").map { it.text })
        assertTrue(lines.atLineBoundary)
    }

    @Test
    fun dropsOnlyIncompleteFragment() {
        lines.resumeAfterHistoryLoss(null)
        assertEquals(listOf(null, "ok"), feed("broken\r\nok\n").map { it.text })
        feed("partial")
        lines.reset()
        assertEquals("next", feed("next\n").single().text)
    }

    @Test
    fun rejectsMalformedUtf8() {
        lines.accept(0xC2.toByte(), 1)
        assertThrows(MalformedInputException::class.java) { lines.accept(10, 2) }
    }

    @Test
    fun acceptsLimitAndRejectsNextByte() {
        val limit = "x".repeat(256 * 1024)
        assertEquals(limit, feed("$limit\n").single().text)
        feed(limit)
        assertThrows(IOException::class.java) { feed("x") }
    }
}
