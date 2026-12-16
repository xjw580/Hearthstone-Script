package club.xiaojiawei.hs.replay

import club.xiaojiawei.hs.api.SyncStatusEnum
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * 验证日志索引、定位、播放与截断恢复
 * @author 肖嘉威
 * @date 2026/12/16 00:00
 */
class ReplayTest {
    @TempDir
    lateinit var directory: Path
    private val path get() = directory.resolve("中文 回放.log")
    private val game = """
        D 23:59:59.000 PowerTaskList.DebugPrintPower() - CREATE_GAME
        D 23:59:59.000 GameState.DebugPrintGame() - PlayerID=1, PlayerName=甲
        D 23:59:59.000 PowerTaskList.DebugPrintPower() - GameEntity EntityID=1
        D 23:59:59.100 PowerTaskList.DebugPrintPower() - tag=STEP value=MAIN_ACTION
        D 23:59:59.200 PowerTaskList.DebugPrintPower() - Player EntityID=2 PlayerID=1
        D 23:59:59.300 PowerTaskList.DebugPrintPower() - Player EntityID=3 PlayerID=2
        D 23:59:59.500 PowerTaskList.DebugPrintPower() - TAG_CHANGE Entity=1 tag=TURN value=1
        D 00:00:00.000 PowerTaskList.DebugPrintPower() - TAG_CHANGE Entity=1 tag=TURN value=2
    """.trimIndent() + "\n"

    @ParameterizedTest
    @ValueSource(strings = ["\r\n", "\n", "\r"])
    fun indexMatchesSequentialReplay(separator: String) {
        val bytes = game.replace("\n", separator)
        Files.writeString(path, bytes + bytes)
        val index = ReplayLoader.scan(path)
        assertEquals(2, index.size)
        assertEquals(bytes.toByteArray().size.toLong(), index.last().startOffset)
        assertEquals(index.last().startOffset, index.first().endOffset)
        val full = ReplayLoader.load(path)
        assertEquals(16L, full.lineCount)
        assertEquals(2, full.games.size)
        for ((i, source) in index.withIndex()) {
            val indexed = ReplayLoader.load(source)
            assertEquals(i + 1, indexed.number)
            assertEquals(listOf(0, 1, 2), indexed.frames.map { it.snapshot.turn })
            assertEquals(full.games[i].frames.map { it.snapshot.entities }, indexed.frames.map { it.snapshot.entities })
            assertEquals(full.games[i].frames.map { it.sourceLine }, indexed.frames.map { it.sourceLine })
            assertEquals(SyncStatusEnum.SYNCHRONIZED, indexed.frames.last().snapshot.syncStatus)
        }
    }

    @Test
    fun appendedDataDoesNotChangeScannedRange() {
        Files.writeString(path, game)
        val source = ReplayLoader.scan(path).single()
        val original = ReplayLoader.load(source)
        Files.writeString(path, game, StandardOpenOption.APPEND)
        assertEquals(original.frames.map { it.snapshot }, ReplayLoader.load(source).frames.map { it.snapshot })
    }

    @Test
    fun detectsTruncatedFileAfterScan() {
        Files.writeString(path, game)
        val source = ReplayLoader.scan(path).single()
        Files.writeString(path, game.dropLast(1))
        assertThrows(IOException::class.java) { ReplayLoader.load(source) }
    }

    @Test
    fun incompleteFinalLineNeverAdvancesTurn() {
        Files.writeString(path, game.dropLast(1))
        val source = ReplayLoader.scan(path).single()
        assertFalse(source.completeTail)
        val frame = ReplayLoader.load(source).frames.last()
        assertEquals(1, frame.snapshot.turn)
        assertTrue("PARTIAL_FILE_LINE" in frame.diagnostics)
        assertEquals(SyncStatusEnum.DESYNCHRONIZED, frame.snapshot.syncStatus)
    }

    @Test
    fun seekAndResumeReachSameSnapshotAcrossMidnight() {
        Files.writeString(path, game)
        val replay = ReplayLoader.load(path).games.single()
        val player = ReplayController(replay)
        assertEquals(1000L, player.durationMillis)
        player.play()
        assertFalse(player.advance(499.0))
        assertTrue(player.advance(1.0))
        assertEquals(1, player.current!!.snapshot.turn)
        player.seek(1)
        assertFalse(player.playing)
        assertFalse(player.advance(500.0))
        player.speed = 2.0
        player.play()
        assertTrue(player.advance(250.0))
        assertEquals(replay.frames.last().snapshot, player.current!!.snapshot)
        assertFalse(player.playing)
        player.play()
        assertEquals(0, player.position)
        player.turn(1)
        assertEquals(1, player.position)
        player.step(-1)
        assertEquals(0, player.position)
    }

    @ParameterizedTest
    @ValueSource(doubles = [-1.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY])
    fun rejectsInvalidSpeeds(speed: Double) {
        val player = ReplayController(ReplayGame(1, emptyList()))
        assertThrows(IllegalArgumentException::class.java) { player.speed = speed }
        assertEquals(1.0, player.speed)
    }
}
