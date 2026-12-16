package club.xiaojiawei.hs.testkit

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.LegalActions
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.core.IncrementalLogLines
import club.xiaojiawei.hs.runtime.ActionResult.StatusEnum
import club.xiaojiawei.hs.sdk.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Clock
import java.time.Duration
import java.util.concurrent.*

/**
 * 用固定日志验证虚拟对局决策、动作及策略会话
 * @author 肖嘉威
 * @date 2026/12/16 00:03
 */
@Tag("integration")
class VirtualGameIntegrationTest {
    private val sample = requireNotNull(javaClass.getResource("/game/turns.txt")).readText()
    private val events = mutableListOf<String>()
    private val mulligan = GameAction.Mulligan(listOf(10))
    private val turn = GameAction.EndTurn()
    private var decideAction: (DecisionContext) -> Decision = { context ->
        Decision.Action(if (context.requestKind == RequestKindEnum.MULLIGAN) mulligan else turn)
    }
    private val fixture = object : StrategyPlugin {
        override fun definition() = plugin("sample", "测试插件", "1") {
            strategy("sample", "测试策略") {
                modes = setOf(RunModeEnum.STANDARD)
                session {
                    object : StrategySession {
                        override fun onSessionStart(context: SessionStart) {
                            events += "start"
                        }

                        override fun decide(context: DecisionContext) = decideAction(context)

                        override fun onSessionEnd(context: SessionEnd) {
                            events += context.reason.name
                        }

                        override fun close() {
                            events += "close"
                        }
                    }
                }
            }
        }

        override fun close() {
            events += "plugin"
        }
    }
    private val harness = VirtualGameHarness(fixture, "sample", "turns", 1, Clock.systemUTC(), emptyMap())
    private val lines = sample.lines()
    private val budget = Duration.ofSeconds(5)

    private fun <T> CompletionStage<T>.await(): T = toCompletableFuture().get(10, TimeUnit.SECONDS)

    @AfterEach
    fun close() {
        harness.closeAsync().await()
        harness.closeAsync().await()
        assertEquals(1, events.count { it == "plugin" })
        assertEquals(events.count { it == "start" }, events.count { it == "close" })
    }

    private fun replay(range: IntRange, input: List<String> = lines) {
        for (index in range) {
            val frame = harness.accept(input[index - 1])
            val snapshot = frame.snapshot
            val me = snapshot.player(1)
            val detail = "turns.txt #$index $frame actions=" + harness.actions()
            assertTrue(frame.parseDiagnostics.isEmpty() && frame.stateDiagnostics.isEmpty(), detail)
            when (index) {
                18 -> {
                    assertEquals("甲", me.entity?.name, detail)
                    assertEquals("乙", me.opponent?.entity?.name, detail)
                    assertTrue(me.firstPlayer, detail)
                    assertEquals(listOf(10), me.hand.map { it.id }, detail)
                    assertEquals(listOf(10), snapshot.choice(1, 7)?.offeredEntityIds, detail)
                }

                21 -> assertEquals(listOf(10), me.deck.map { it.id }, detail)
                24 -> assertEquals(listOf(10), me.hand.map { it.id }, detail)
                27 -> {
                    assertTrue(me.hand.isEmpty(), detail)
                    assertEquals(listOf(10), me.minions.map { it.id }, detail)
                }

                30 -> {
                    assertTrue(me.minions.isEmpty(), detail)
                    assertEquals(listOf(10), me.graveyard.map { it.id }, detail)
                }

                33 -> {
                    assertEquals(1, snapshot.currentPlayerId, detail)
                    assertEquals(listOf(turn), LegalActions.available(snapshot, 1), detail)
                }

                39 -> {
                    assertEquals(2, snapshot.currentPlayerId, detail)
                    assertTrue(LegalActions.available(snapshot, 1).isEmpty(), detail)
                }

                40 -> assertEquals(SyncStatusEnum.ENDED, snapshot.syncStatus, detail)
            }
        }
    }

    private fun send(id: String, expected: GameAction, kind: RequestKindEnum) {
        val ticket = harness.decide(kind, id, null, budget).await()
        assertEquals(expected, (ticket.decision as Decision.Action).action)
        val result = harness.execute(ticket).await()
        assertEquals(StatusEnum.SENT, result.status, result.detail)
        assertEquals(ticket.context.snapshot.version, harness.actions().last().observedVersion)
    }

    private fun play(id: String, input: List<String>) {
        replay(1..18, input)
        send("$id-m", mulligan, RequestKindEnum.MULLIGAN)
        replay(19..33, input)
        assertTrue(harness.resolve("$id-m", StatusEnum.CONFIRMED))
        send("$id-t", turn, RequestKindEnum.TURN)
        replay(34..39, input)
        assertTrue(harness.resolve("$id-t", StatusEnum.CONFIRMED))
        val opponent = harness.decide(RequestKindEnum.TURN, "$id-other", null, budget).await()
        assertEquals(StatusEnum.REJECTED, harness.execute(opponent).await().status)
        replay(40..40, input)
        harness.awaitSessionEnd().await()
        assertEquals(
            listOf(mulligan, turn),
            harness.actions().filter { it.actionId.startsWith("$id-") }.map { it.action })
    }

    @ParameterizedTest(name = "GAME-01..04, GAME-08 块大小 {0}")
    @ValueSource(ints = [1, 2, 7, 64, 255, 4096])
    fun sequentialGamesMatchChunkedPlayback(chunkSize: Int) {
        play("first", lines)
        val first = harness.snapshot()
        assertEquals(listOf("start", "GAME_ENDED", "close"), events)
        val decoder = IncrementalLogLines("Power")
        var offset = 0L
        val chunks = (sample.trimEnd() + "\r\n").toByteArray().asIterable().chunked(chunkSize)
        val split = chunks.flatMap { chunk -> chunk.mapNotNull { decoder.accept(it, ++offset)?.text } }
        play("second", split)
        assertEquals(first.entities, harness.snapshot().entities)
        assertEquals(listOf("start", "GAME_ENDED", "close", "start", "GAME_ENDED", "close"), events)
        assertEquals(listOf(mulligan, turn, mulligan, turn), harness.actions().map { it.action })
    }

    @Test
    fun game05RejectsDuplicateDecisionAndRepeatedExecution() {
        replay(1..33)
        val ticket = harness.decide(RequestKindEnum.TURN, "same", null, budget).await()
        val error = assertThrows(ExecutionException::class.java) {
            harness.decide(RequestKindEnum.TURN, "same", null, budget).await()
        }
        assertInstanceOf(IllegalArgumentException::class.java, error.cause)
        assertEquals(StatusEnum.SENT, harness.execute(ticket).await().status)
        assertEquals(StatusEnum.REJECTED, harness.execute(ticket).await().status)
        assertEquals(listOf(turn), harness.actions().map { it.action })
    }

    @ParameterizedTest(name = "GAME-01 换牌候选失效于 {0}")
    @ValueSource(ints = [21, 22, 23, 24, 30, 33])
    fun rejectsMulliganAfterChoiceWasAnswered(line: Int) {
        replay(1..18)
        val ticket = harness.decide(RequestKindEnum.MULLIGAN, "replace", null, budget).await()
        replay(19..line)
        assertEquals(StatusEnum.REJECTED, harness.execute(ticket).await().status)
        assertTrue(harness.actions().isEmpty())
    }

    @ParameterizedTest(name = "GAME-01 未提供的换牌实体 {0}")
    @ValueSource(ints = [1, 2, 3, 999])
    fun rejectsInvalidMulliganTargets(entityId: Int) {
        replay(1..18)
        decideAction = { Decision.Action(GameAction.Mulligan(listOf(entityId))) }
        val ticket = harness.decide(RequestKindEnum.MULLIGAN, "invalid", null, budget).await()
        assertEquals(StatusEnum.REJECTED, harness.execute(ticket).await().status)
        assertTrue(harness.actions().isEmpty())
    }

    @ParameterizedTest(name = "GAME-02 换回合后执行旧动作于 {0}")
    @ValueSource(ints = [34, 35, 36, 37, 38, 39, 40])
    fun rechecksTurnOwnershipImmediatelyBeforeSend(line: Int) {
        replay(1..33)
        val ticket = harness.decide(RequestKindEnum.TURN, "stale", null, budget).await()
        replay(34..line)
        assertEquals(StatusEnum.REJECTED, harness.execute(ticket).await().status)
        assertTrue(harness.actions().isEmpty())
    }

    @ParameterizedTest(name = "GAME-05 动作终态 {0}")
    @EnumSource(StatusEnum::class, names = ["CONFIRMED", "TIMED_OUT", "REJECTED", "EXECUTED", "UNKNOWN"])
    fun requiresExactlyOneMatchingResolution(status: StatusEnum) {
        replay(1..33)
        send("pending", turn, RequestKindEnum.TURN)
        assertFalse(harness.resolve("foreign", status))
        val error = assertThrows(ExecutionException::class.java) {
            harness.decide(RequestKindEnum.TURN, "blocked", null, budget).await()
        }
        assertInstanceOf(IllegalStateException::class.java, error.cause)
        assertTrue(harness.resolve("pending", status))
        assertFalse(harness.resolve("pending", status))
        val next = harness.decide(RequestKindEnum.TURN, "next", null, budget).await()
        assertEquals(turn, (next.decision as Decision.Action).action)
        assertEquals("pending", harness.actions().single().actionId)
    }

    @Test
    fun game06FinishedInputCancelsPendingDecision() {
        replay(1..33)
        val ticket = harness.decide(RequestKindEnum.TURN, "pending", null, budget).await()
        assertFalse(harness.finish().decisionReady)
        assertEquals(StatusEnum.REJECTED, harness.execute(ticket).await().status)
        assertTrue(harness.actions().isEmpty())
    }

    @Test
    fun game08NextGameRejectsLateFeedbackAndForeignTicket() {
        replay(1..33)
        val first = harness.decide(RequestKindEnum.TURN, "first", null, budget).await()
        replay(34..40)
        harness.awaitSessionEnd().await()
        replay(1..33)
        send("second", turn, RequestKindEnum.TURN)
        assertEquals(StatusEnum.REJECTED, harness.execute(first).await().status)
        assertFalse(harness.resolve("first", StatusEnum.CONFIRMED))
        assertTrue(harness.resolve("second", StatusEnum.CONFIRMED))
        assertEquals("second", harness.actions().single().actionId)
    }

    @ParameterizedTest(name = "GAME-06 中断于 {0}")
    @ValueSource(ints = [1, 12, 16, 17, 25, 26, 28, 29, 31, 32])
    fun incompleteStateCannotDispatch(line: Int) {
        replay(1..line)
        val error = assertThrows(ExecutionException::class.java) {
            harness.decide(RequestKindEnum.TURN, "early", null, budget).await()
        }
        assertInstanceOf(IllegalStateException::class.java, error.cause)
        assertTrue(harness.actions().isEmpty())
        replay(line + 1..33)
        send("next", turn, RequestKindEnum.TURN)
        assertEquals(1, harness.actions().size)
    }

    @Test
    fun game06SupersedesBlockedDecision() {
        replay(1..33)
        val entered = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        decideAction = { context ->
            if (context.decisionId == "old") {
                entered.countDown()
                try {
                    blocked.await(10, TimeUnit.SECONDS)
                } catch (interrupted: InterruptedException) {
                    context.cancellation.throwIfCancelled()
                    throw interrupted
                }
            }
            Decision.Action(turn)
        }
        val previous = harness.decide(RequestKindEnum.TURN, "old", null, budget)
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            send("new", turn, RequestKindEnum.TURN)
            assertTrue(previous.toCompletableFuture().isCompletedExceptionally)
            assertEquals("new", harness.actions().single().actionId)
        } finally {
            blocked.countDown()
        }
    }

    @Test
    fun game07ReportsStrategyFailure() {
        replay(1..33)
        val failure = IllegalStateException("strategy failure")
        decideAction = { throw failure }
        val error = assertThrows(ExecutionException::class.java) {
            harness.decide(RequestKindEnum.TURN, "failure", null, budget).await()
        }
        assertSame(failure, error.cause)
        assertTrue(harness.actions().isEmpty())
    }

    @Test
    fun game07TimesOutBlockedStrategyWithoutDispatch() {
        replay(1..33)
        val blocked = CountDownLatch(1)
        decideAction = {
            blocked.await(10, TimeUnit.SECONDS)
            Decision.Action(turn)
        }
        try {
            val error = assertThrows(ExecutionException::class.java) {
                harness.decide(RequestKindEnum.TURN, "timeout", null, Duration.ofMillis(100)).await()
            }
            assertInstanceOf(TimeoutException::class.java, error.cause)
            assertTrue(harness.actions().isEmpty())
        } finally {
            blocked.countDown()
        }
    }
}
