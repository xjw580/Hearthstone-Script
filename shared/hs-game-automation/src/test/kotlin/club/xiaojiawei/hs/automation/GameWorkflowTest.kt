package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.automation.GameWorkflow.KindEnum
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.util.concurrent.CancellationException

/**
 * 验证任务互斥、取消和重试时限
 * @author 肖嘉威
 * @date 2026/12/16 00:12
 */
class GameWorkflowTest {
    private var now = 0L
    private val workflow = GameWorkflow { now }

    private fun begin(kind: KindEnum, page: Long = 1) = workflow.begin(kind, 1, page) { true }

    @ParameterizedTest
    @EnumSource(KindEnum::class, names = ["RECONNECT"], mode = EnumSource.Mode.EXCLUDE)
    fun staleCompletionCannotReleaseNewTask(kind: KindEnum) {
        assertNull(workflow.begin(kind, 1, 1) { false })
        val first = requireNotNull(begin(kind))
        assertTrue(workflow.isRunning)
        assertNull(begin(KindEnum.ENTRY))
        val reconnect = requireNotNull(begin(KindEnum.RECONNECT))
        assertNull(begin(KindEnum.RECONNECT))
        workflow.cancel()
        assertThrows(CancellationException::class.java, first::checkCurrent)
        assertThrows(CancellationException::class.java, reconnect::checkCurrent)
        val next = requireNotNull(begin(kind, 2))
        first.finish()
        assertTrue(next.isCurrent())
        next.cancel()
        assertFalse(workflow.isRunning)
    }

    @ParameterizedTest
    @EnumSource(KindEnum::class, names = ["CONCEDE", "SETTLEMENT", "FATAL"])
    fun successfulRecoveryIsNotRepeatedOnSamePage(kind: KindEnum) {
        requireNotNull(begin(kind)).finish()
        assertNull(begin(kind))
        val next = requireNotNull(begin(kind, 2))
        next.finish()
        assertFalse(workflow.isRunning)
    }

    @ParameterizedTest
    @EnumSource(KindEnum::class, names = ["ENTRY", "MATCH", "SETTLEMENT"])
    fun retryBecomesAvailableAtExactDeadline(kind: KindEnum) {
        requireNotNull(begin(kind)).finish(false)
        now = Duration.ofMillis(GameWorkflow.MATCH_RETRY_MILLIS).toNanos() - 1
        assertNull(begin(kind))
        now++
        requireNotNull(begin(kind)).finish()
        assertFalse(workflow.isRunning)
    }

    @Test
    fun recoveryInvalidatesPreviousInputAndReleasesOnlyOnce() {
        val gate = GameRequestGate()
        val revision = gate.revision
        val lock = gate.acquireRecovery {}
        lock.use {
            assertTrue(gate.recovering)
            assertNull(gate.tryAcquire())
            assertThrows(ActionInputRejected::class.java) { gate.acquire {} }
            assertThrows(IllegalStateException::class.java) { gate.acquireRecovery {} }
        }
        lock.close()
        assertFalse(gate.recovering)
        assertThrows(ActionInputRejected::class.java) { gate.checkAvailable(revision) }
        gate.acquire {}.use { assertNull(gate.tryAcquire()) }
    }

    @Test
    fun cancelledRecoveryRestoresAvailability() {
        val gate = GameRequestGate()
        assertThrows(CancellationException::class.java) { gate.acquireRecovery { throw CancellationException() } }
        assertFalse(gate.recovering)
        requireNotNull(gate.tryAcquire()).close()
    }

    @ParameterizedTest
    @ValueSource(strings = ["absent", "closed", "lost", "timeout", "cancelled"])
    fun errorPopupUsesSingleDismissalAndBoundedConfirmation(outcome: String) {
        var clicks = 0
        val waits = mutableListOf<Duration>()
        val action = MatchingErrorDismissal(
            checkCancelled = { if (outcome == "cancelled") throw CancellationException() },
            readInitial = { outcome != "absent" },
            dismiss = { clicks++ },
            readAfterDismissal = { remaining ->
                waits += remaining
                now += Duration.ofSeconds(1).toNanos()
                when (outcome) {
                    "lost" -> null
                    "closed" -> false
                    else -> true
                }
            },
            nanoTime = { now }
        )
        when (outcome) {
            "absent" -> assertFalse(action.dismissIfPresent())
            "closed" -> assertTrue(action.dismissIfPresent())
            "lost" -> assertThrows(GameResponseUnavailable::class.java) { action.dismissIfPresent() }
            "timeout" -> assertThrows(ActionInputRejected::class.java) { action.dismissIfPresent() }
            "cancelled" -> assertThrows(CancellationException::class.java) { action.dismissIfPresent() }
        }
        assertEquals(if (outcome in setOf("cancelled", "absent")) 0 else 1, clicks)
        assertEquals(if (outcome == "timeout") 5 else clicks, waits.size)
        assertEquals(waits.indices.map { Duration.ofSeconds(5L - it) }, waits)
    }
}
