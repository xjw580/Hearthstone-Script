package club.xiaojiawei.hs.host

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 验证工作规则、输入许可和对局计划的生命周期
 * @author 肖嘉威
 * @date 2026/12/16 00:09
 */
@Tag("integration")
class WorkPlanIntegrationTest {
    private val runtime = WorkRuntime()
    private val plans = GamePlanLifecycle<Any>(runtime)
    private val rule = WorkRule<String, String>(true, WorkTime(LocalTime.of(8, 0), LocalTime.of(9, 0)), "a")

    private fun start(): WorkPlanScope {
        val revision = runtime.revision
        assertTrue(runtime.setPaused(false, revision))
        assertTrue(runtime.isWaiting(revision))
        assertTrue(runtime.startWorking(revision))
        assertTrue(runtime.setLobbyAllowed(revision, true))
        assertTrue(runtime.setStrategyAllowed(revision, true))
        return WorkPlanScope(revision, rule)
    }

    @Test
    fun permissionOrderAndRepeatedStartsRespectActiveRevision() {
        assertFalse(runtime.startWorking(0))
        assertTrue(runtime.setPaused(false))
        assertFalse(runtime.setPaused(false))
        assertTrue(runtime.startWorking(0))
        assertFalse(runtime.setStrategyAllowed(0, true))
        assertTrue(runtime.setLobbyAllowed(0, true))
        assertTrue(runtime.setStrategyAllowed(0, true))
        assertTrue(runtime.startWorking(0))
        assertTrue(runtime.isStrategyAllowed(0))
        assertTrue(runtime.setLobbyAllowed(0, false))
        assertFalse(runtime.isStrategyAllowed(0))
        assertEquals(1L, runtime.stopWorking(0))
        assertNull(runtime.stopWorking(0))
        assertFalse(runtime.isWorking(0))
        assertTrue(runtime.isWaiting(1))
    }

    @Test
    fun pausePreventsStaleCallbacksFromOverwritingNewWork() {
        val old = start()
        val prepared = requireNotNull(plans.publish(old, Any(), rule, rule))
        assertTrue(runtime.setPaused(true))
        plans.pause(false)
        assertFalse(runtime.setPaused(true))
        assertNull(plans.current)
        assertFalse(runtime.lobbyAllowed || runtime.strategyAllowed)
        val next = start()
        assertFalse(plans.beginMatching(prepared, rule, rule, false))
        assertFalse(runtime.setPaused(true, old.revision))
        assertNull(runtime.stopWorking(old.revision))
        assertTrue(runtime.isStrategyAllowed(next.revision))
        assertNull(plans.publish(old, Any(), rule, rule))
        assertNotNull(plans.publish(next, Any(), rule, rule))
    }

    @Test
    fun preservesMatchingPlanUntilGameActuallyEnds() {
        val scope = start()
        val first = requireNotNull(plans.publish(scope, Any(), rule, rule))
        assertSame(first, plans.publish(scope, Any(), rule, rule))
        assertTrue(plans.beginMatching(first, rule, rule, false))
        assertTrue(plans.ownsMatching)
        assertNull(plans.publish(scope, Any(), rule, rule))
        assertEquals(WorkHandoffEnum.CANCEL_MATCHING, plans.handoff(rule, rule.copy(account = "b"), false, false))
        assertFalse(plans.finishMatching(first, true))
        assertFalse(plans.ownsMatching)
        assertNull(plans.reusable(scope))
        assertFalse(plans.applyHandoff(WorkHandoffEnum.WAIT))
        plans.finishGame(Any(), false)
        assertSame(first, plans.current)
        plans.finishGame(first.plan, false)
        assertNull(plans.current)
    }

    @Test
    fun partialStartupNeverGrantsInputOrPublishesPlan() {
        assertTrue(runtime.setPaused(false))
        assertTrue(runtime.startWorking(0))
        assertNull(plans.publish(WorkPlanScope(0, rule), Any(), rule, rule))
        assertTrue(runtime.invalidatePendingWork(false))
        assertFalse(runtime.setLobbyAllowed(0, true))
        assertFalse(runtime.strategyAllowed || runtime.lobbyAllowed)
        assertNull(plans.current)
    }

    @Test
    fun replacingRuleInvalidatesPreparedPlanEvenWhenValuesMatch() {
        val scope = start()
        val plan = requireNotNull(plans.publish(scope, Any(), rule, rule))
        val replacement = rule.copy()
        assertFalse(plans.beginMatching(plan, rule, replacement, false))
        assertNull(plans.reusable(WorkPlanScope(runtime.revision, replacement)))
        assertTrue(plans.applyHandoff(WorkHandoffEnum.APPLY_RULE))
        assertNull(plans.current)
    }

    @ParameterizedTest
    @ValueSource(strings = ["07:59:59", "08:00:00", "08:59:59", "09:00:59", "09:01:00"])
    fun scheduleMatchesMinuteBoundariesAndSkipsDisabledRules(clock: String) {
        val set = WorkRuleSet("weekday", "工作日", listOf(rule.copy(enable = false), rule, rule.copy()))
        val current = WorkSchedule.current(listOf(set), listOf("weekday"), LocalDateTime.parse("2026-12-14T$clock"))
        val expected = if (clock in "08:00:00".."09:00:59") rule else null
        assertSame(expected, current)
    }

    @Test
    fun differentAccountsCannotShareTheLastMinute() {
        val next = rule.copy(account = "b", workTime = WorkTime(LocalTime.of(9, 0), LocalTime.NOON))
        fun conflicts(second: WorkRule<String, String>) =
            WorkSchedule.conflicts(listOf(WorkRuleSet("day", "工作日", listOf(rule, second))), null)
        assertEquals(1, conflicts(next).size)
        assertTrue(conflicts(next.copy(account = "a")).isEmpty())
        assertTrue(conflicts(next.copy(enable = false)).isEmpty())
    }
}
