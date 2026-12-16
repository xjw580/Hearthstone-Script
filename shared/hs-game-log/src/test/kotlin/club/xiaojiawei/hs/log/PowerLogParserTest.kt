package club.xiaojiawei.hs.log

import club.xiaojiawei.hs.log.ProtocolEvent.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * 验证协议记录顺序和增量数据包边界
 * @author 肖嘉威
 * @date 2026/12/15 23:53
 */
class PowerLogParserTest {
    private val parser = PowerLogParser()
    private var sequence = 0L

    private fun accept(body: String, method: String = "PowerTaskList.DebugPrintPower") =
        parser.accept(LogRecord("Power.log", ++sequence, "$method() - $body"))

    private fun option(body: String) = accept(body, "GameState.DebugPrintOptions")

    @ParameterizedTest
    @ValueSource(strings = ["Power", "POWER.LOG", "power"])
    fun acceptsTimestampAndInstanceContext(source: String) {
        val line = "D 10:15:02.150 PowerTaskList [1] (Client.Task).DebugPrintPower() - CREATE_GAME"
        val record = LogRecord(source, 1, line)
        assertEquals(record, (parser.accept(record).events.single() as GameCreated).record)
    }

    @Test
    fun ignoresOtherSourcesAndMirroredEntityStream() {
        val line = "TAG_CHANGE Entity=1 tag=TURN value=2"
        assertEquals(ParseResult.empty(), parser.accept(LogRecord("Screen", 100, line)))
        assertEquals(ParseResult.empty(), accept(line, "GameState.DebugPrintPower"))
        assertEquals("2", (accept(line).events.single() as TagChanged).value)
    }

    @Test
    fun rejectsRepeatedSequenceButPreservesRepeatedContent() {
        val line = "PowerTaskList.DebugPrintPower() - TAG_CHANGE Entity=1 tag=TURN value=1"
        val record = LogRecord("Power", 1, line)
        assertEquals(1, parser.accept(record).events.size)
        val repeated = parser.accept(record)
        assertTrue(repeated.events.isEmpty())
        assertEquals("NON_MONOTONIC_SEQUENCE", repeated.diagnostics.single().code)
        assertEquals(1, parser.accept(record.copy(sequence = 2)).events.size)
    }

    @Test
    fun publishesCompleteEntityBeforeFollowingChange() {
        assertTrue(accept("FULL_ENTITY - Creating ID=10 CardID=SAMPLE").events.isEmpty())
        assertTrue(accept("tag=FUTURE value=abc").events.isEmpty())
        assertTrue(parser.hasPendingPacket())
        assertEquals(1L, parser.retainedEventRecords().single().sequence)
        val events = accept("TAG_CHANGE Entity=10 tag=ATK value=4").events
        assertEquals(2, events.size)
        val entity = events.first() as EntityUpsert
        assertEquals(10, entity.entityId)
        assertEquals("SAMPLE", entity.cardId)
        assertEquals("abc", entity.tags["FUTURE"])
        assertEquals("ATK", (events.last() as TagChanged).tag)
        assertFalse(parser.hasPendingPacket())
    }

    @ParameterizedTest
    @CsvSource(
        "PowerTaskList.DebugPrintPower,GameEntity EntityID=1,TRUNCATED_ENTITY",
        "PowerTaskList.DebugPrintPower,META_DATA - Meta=DAMAGE Data=2 InfoCount=1,TRUNCATED_DAMAGE_PACKET",
        "GameState.DebugPrintOptions,id=4,TRUNCATED_OPTIONS",
        "GameState.DebugPrintEntityChoices,id=3 Player=甲 TaskList=1 ChoiceType=MULLIGAN CountMin=0 CountMax=1,TRUNCATED_CHOICE"
    )
    fun dropsPartialPacketsOnFinish(method: String, line: String, expected: String) {
        accept(line, method)
        assertTrue(parser.hasPendingPacket())
        val result = parser.finish()
        assertTrue(result.events.isEmpty())
        assertEquals(expected, result.diagnostics.single().code)
        assertEquals(ParseResult.empty(), parser.finish())
        assertTrue(parser.retainedEventRecords().isEmpty())
        assertEquals("PARSER_FINISHED", accept("CREATE_GAME").diagnostics.single().code)
        parser.reset()
        sequence = 0
        assertTrue(accept("CREATE_GAME").events.single() is GameCreated)
    }

    @ParameterizedTest
    @CsvSource(
        "tag=ZONE value=PLAY,ORPHAN_CREATION_TAG",
        "BLOCK_END,UNMATCHED_BLOCK_END",
        "TAG_CHANGE Entity=1,UNSUPPORTED_POWER_RECORD",
        "Player EntityID=2 PlayerID=0,MALFORMED_RECORD",
        "FULL_ENTITY - Creating ID=8,MALFORMED_RECORD",
        "BLOCK_START BlockType=PLAY,MALFORMED_RECORD"
    )
    fun reportsMalformedRecords(line: String, expected: String) {
        val result = accept(line)
        assertTrue(result.events.isEmpty())
        assertEquals(expected, result.diagnostics.single().code)
        assertEquals(ParseDiagnostic.SeverityEnum.ERROR, result.diagnostics.single().severity)
    }

    @Test
    fun emitsOneDamageEventPerTarget() {
        accept("META_DATA - Meta=DAMAGE Data=3 InfoCount=2")
        val first = accept("Info[0] = 5").events.single() as DamageObserved
        assertTrue(parser.hasPendingPacket())
        val second = accept("Info[1] = 8").events.single() as DamageObserved
        assertEquals(listOf(5, 8), listOf(first.target.entityId, second.target.entityId))
        assertEquals(listOf(3, 3), listOf(first.amount, second.amount))
        assertFalse(parser.hasPendingPacket())
    }

    @Test
    fun lateTargetRevokesStableOptionsUntilProtocolBoundary() {
        assertTrue(option("id=7").events.single() is OptionsStarted)
        assertTrue(parser.publishStableDiskOptions().events.isEmpty())
        option("option 0 type=POWER mainEntity=10 error=NONE errorParam=")
        val initial = parser.publishStableDiskOptions().events.single() as OptionsOffered
        assertFalse(parser.hasPendingPacket())
        assertTrue(parser.publishStableDiskOptions().events.isEmpty())
        assertTrue(option("target 0 entity=11 error=NONE errorParam=").events.single() is OptionsStarted)
        assertTrue(parser.hasPendingPacket())
        val final = accept("TAG_CHANGE Entity=1 tag=TURN value=2").events.first() as OptionsOffered
        assertTrue(initial.options.single().targets.isEmpty())
        assertEquals(11, final.options.single().targets.single().entity?.entityId)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 2])
    fun rejectsDuplicateAndMissingOptionIndices(index: Int) {
        option("id=7")
        option("option 0 type=POWER mainEntity=10 error=NONE errorParam=")
        val result = option("option $index type=POWER mainEntity=11 error=NONE errorParam=")
        assertEquals("MALFORMED_RECORD", result.diagnostics.single().code)
        assertTrue(parser.publishStableDiskOptions().events.isEmpty())
        assertTrue(accept("TAG_CHANGE Entity=1 tag=TURN value=2").events.first() is OptionsInvalidated)
    }
}
