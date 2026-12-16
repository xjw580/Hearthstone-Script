package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.log.LogRecord
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.TreeMap

/**
 * 有限 Power.log 回放及诊断，不依赖插件和动作执行器。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object PowerLogReplay {
    @Throws(IOException::class)
    fun replay(path: Path, sessionId: String): Report {
        val initialSize = Files.size(path)
        var endsWithNewline = initialSize == 0L
        if (initialSize > 0) {
            Files.newByteChannel(path).use { channel ->
                val last = ByteBuffer.allocate(1)
                channel.position(initialSize - 1)
                if (channel.read(last) == 1) endsWithNewline = last.array()[0] in byteArrayOf('\n'.code.toByte(), '\r'.code.toByte())
            }
        }
        val session = GameLogSession(sessionId)
        val diagnostics = sortedMapOf<String, Long>()
        var count = 0L
        Files.newBufferedReader(path, StandardCharsets.UTF_8).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                val next = reader.readLine()
                if (next == null && !endsWithNewline) {
                    collect(session.inputFailed("PARTIAL_FILE_LINE", "Recording ends inside a line"), diagnostics)
                    break
                }
                collect(session.accept(LogRecord("Power", ++count, line)), diagnostics)
                line = next
            }
        }
        if (Files.size(path) != initialSize) {
            collect(session.inputFailed("FILE_CHANGED_DURING_REPLAY", "Use a stable recording for deterministic replay"), diagnostics)
        }
        val finalFrame = session.finish()
        collect(finalFrame, diagnostics)
        return Report(count, finalFrame.snapshot, diagnostics)
    }

    private fun collect(frame: GameLogSession.Frame, counts: MutableMap<String, Long>) {
        frame.parseDiagnostics.forEach { counts.merge(it.code, 1L, Long::plus) }
        frame.stateDiagnostics.forEach { counts.merge(it.code, 1L, Long::plus) }
    }

    class Report(val lineCount: Long, val snapshot: GameSnapshot, diagnosticCounts: Map<String, Long>) {
        val diagnosticCounts: Map<String, Long> = java.util.Map.copyOf(diagnosticCounts)
        fun lineCount() = lineCount
        fun snapshot() = snapshot
        fun diagnosticCounts() = diagnosticCounts
        override fun equals(other: Any?) = other is Report && lineCount == other.lineCount && snapshot == other.snapshot && diagnosticCounts == other.diagnosticCounts
        override fun hashCode() = java.util.Objects.hash(lineCount, snapshot, diagnosticCounts)
        override fun toString() = "Report(lineCount=$lineCount, snapshot=$snapshot, diagnosticCounts=$diagnosticCounts)"
    }

    @JvmStatic
    @Throws(IOException::class)
    fun main(args: Array<String>) {
        require(args.size == 1) { "Usage: PowerLogReplay <Power.log>" }
        val report = replay(Path.of(args[0]), "offline-replay")
        println("lines=${report.lineCount}, entities=${report.snapshot.entities.size}, choices=${report.snapshot.choices.size}, status=${report.snapshot.syncStatus}")
        TreeMap(report.diagnosticCounts).forEach { (code, count) -> println("$code=$count") }
    }
}
