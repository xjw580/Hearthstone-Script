package club.xiaojiawei.hs.app.service

import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

/**
 * 自动恢复退避与稳定运行边界测试
 * @author 肖嘉威
 * @date 2026/12/15 23:54
 */
class RecoveryBackoffTest {
    private var now = 0L
    private val backoff = RecoveryBackoff { now }

    @Test
    fun consecutiveFailuresAreCappedUntilReset() {
        assertEquals(listOf(10L, 20L, 40L, 60L, 60L), List(5) { backoff.failed() })
        backoff.reset()
        assertEquals(10L, backoff.failed())
    }

    @Test
    fun repeatedReadyDoesNotRestartHealthyPeriod() {
        backoff.failed()
        backoff.ready()
        now = TimeUnit.MINUTES.toNanos(2) - 1
        backoff.ready()
        now++
        assertEquals(10L, backoff.failed())
    }

    @Test
    fun interruptedHealthyPeriodDoesNotAccumulate() {
        backoff.failed()
        backoff.ready()
        now = TimeUnit.MINUTES.toNanos(2) - 1
        assertEquals(20L, backoff.failed())
        now++
        assertEquals(40L, backoff.failed())
    }
}
