package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.log.EventInterval
import club.xiaojiawei.hs.log.LogRecord
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * 验证对局事件、快照和决策边界
 * @author 肖嘉威
 * @date 2026/12/15 23:59
 */
class GameLogSessionTest {
    private val game = GameLogSession("sample")
    private var sequence = 0L

    private fun power(body: String): GameLogSession.Frame {
        val frame = game.accept(LogRecord("Power", ++sequence, "PowerTaskList.DebugPrintPower() - $body"))
        assertTrue(frame.parseDiagnostics.isEmpty(), "$sequence $frame")
        return frame
    }

    private fun start(): GameLogSession.Frame {
        power("CREATE_GAME")
        power("GameEntity EntityID=1")
        power("tag=STEP value=MAIN_ACTION")
        power("Player EntityID=2 PlayerID=1")
        power("tag=CURRENT_PLAYER value=1")
        power("Player EntityID=3 PlayerID=2")
        assertFalse(power("tag=CURRENT_PLAYER value=0").decisionReady)
        return power("TAG_CHANGE Entity=GameEntity tag=TURN value=1")
    }

    private fun change(id: Int, tag: String, value: String) =
        power("TAG_CHANGE Entity=$id tag=$tag value=$value")

    private fun draw(): GameLogSession.Frame {
        power("FULL_ENTITY - Creating ID=10 CardID=SAMPLE")
        power("tag=CARDTYPE value=MINION")
        power("tag=CONTROLLER value=1")
        power("tag=ZONE value=DECK")
        return change(10, "ZONE", "HAND")
    }

    @Test
    fun tracksTurnAndPlayerIndependently() {
        val first = start()
        assertTrue(first.decisionReady)
        assertEquals(1, first.snapshot.currentPlayerId)
        assertNull(change(2, "CURRENT_PLAYER", "0").snapshot.currentPlayerId)
        assertEquals(2, change(3, "CURRENT_PLAYER", "1").snapshot.currentPlayerId)
        val second = change(1, "TURN", "2").snapshot
        assertEquals(2, second.turn)
        assertTrue(second.player(2).currentPlayer)
        assertEquals(1, first.snapshot.turn)
        assertTrue(first.snapshot.player(1).currentPlayer)
    }

    @Test
    fun movementAndDeathRetainIdentityAndPlayHistory() {
        start()
        val hand = draw().snapshot.player(1)
        assertEquals(10, hand.hand.single().id)
        assertTrue(hand.deck.isEmpty())
        val block = power("BLOCK_START BlockType=PLAY Entity=10 EffectCardId=")
        assertFalse(block.decisionReady)
        val board = change(10, "ZONE", "PLAY").snapshot.player(1)
        assertTrue(board.hand.isEmpty())
        assertEquals(10, board.minions.single().id)
        change(10, "DAMAGE", "4")
        val dead = change(10, "ZONE", "GRAVEYARD")
        assertTrue(dead.snapshot.player(1).board.isEmpty())
        val entity = dead.snapshot.player(1).graveyard.single()
        assertEquals("SAMPLE", entity.cardId)
        assertEquals("4", entity.tags["DAMAGE"])
        assertEquals(ZoneEnum.HAND, hand.hand.single().zone)
        assertFalse(dead.decisionReady)
        val resolved = power("BLOCK_END")
        assertTrue(resolved.decisionReady)
        val play = resolved.history.plays.single()
        assertEquals(10, play.entityId)
        assertEquals(1, play.playerId)
        assertEquals(1, play.turn)
    }

    @ParameterizedTest
    @CsvSource("3,0,0,3", "3,2,1,2", "0,2,0,0", "10,10,2,2")
    fun resourcesRespectSpentAndTemporaryMana(base: String, used: String, temporary: String, expected: Int) {
        start()
        change(2, "RESOURCES", base)
        change(2, "RESOURCES_USED", used)
        val snapshot = change(2, "TEMP_RESOURCES", temporary).snapshot
        assertEquals(expected, snapshot.player(1).availableResources)
        assertEquals(0, snapshot.player(2).availableResources)
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 2])
    fun gapsOrDuplicatesDisableActionsUntilRebuild(delta: Int) {
        val first = start()
        val broken = game.accept(LogRecord("Power", sequence + delta, "PowerTaskList.DebugPrintPower() - CREATE_GAME"))
        assertFalse(broken.decisionReady)
        assertEquals(SyncStatusEnum.DESYNCHRONIZED, broken.snapshot.syncStatus)
        assertEquals("SOURCE_SEQUENCE", broken.stateDiagnostics.single().code)
        game.beginRebuild()
        sequence = 0
        val restored = start()
        assertTrue(restored.decisionReady)
        assertEquals(first.snapshot.entities, restored.snapshot.entities)
        assertTrue(restored.snapshot.version.epoch > first.snapshot.version.epoch)
    }

    @Test
    fun secondGameDoesNotInheritEntitiesOrEventCursors() {
        start()
        val first = draw()
        val second = start()
        assertTrue(second.snapshot.player(1).hand.isEmpty())
        assertTrue(second.history.eventsSince(first.history.cursor) is EventInterval.Unavailable)
        assertTrue(second.snapshot.version.epoch > first.snapshot.version.epoch)
    }

    @Test
    fun endingPreventsFurtherActionsAndFinishClosesInput() {
        start()
        val ended = change(1, "STATE", "COMPLETE")
        assertEquals(SyncStatusEnum.ENDED, ended.snapshot.syncStatus)
        assertFalse(ended.decisionReady)
        assertFalse(game.finish().decisionReady)
        assertThrows(IllegalStateException::class.java) { game.finish() }
        assertThrows(IllegalStateException::class.java) { power("CREATE_GAME") }
    }

    @Test
    fun incompleteEntityNeverLeaksIntoSnapshot() {
        start()
        assertFalse(power("FULL_ENTITY - Creating ID=10 CardID=SAMPLE").decisionReady)
        val frame = game.finish()
        assertFalse(frame.snapshot.entities.containsKey(10))
        assertEquals("TRUNCATED_ENTITY", frame.parseDiagnostics.single().code)
        assertEquals(SyncStatusEnum.DESYNCHRONIZED, frame.snapshot.syncStatus)
    }
}
