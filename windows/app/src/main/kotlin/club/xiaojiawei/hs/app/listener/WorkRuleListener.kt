package club.xiaojiawei.hs.app.listener

import club.xiaojiawei.hs.app.bean.WorkRule
import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.service.WorkSchedule
import club.xiaojiawei.hs.app.service.execute
import club.xiaojiawei.hs.app.status.GameStatisticsState
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.status.WorkRuleStatus
import club.xiaojiawei.hs.app.utils.LRunnable
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.host.OperateEnum
import club.xiaojiawei.hs.host.WorkCompletion
import javafx.beans.value.ChangeListener
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.ranges.rangeTo

/**
 * 工作状态
 *
 * @author 肖嘉威
 * @date 2023/9/10 22:04
 */
object WorkRuleListener {
    private var checkWorkTask: ScheduledFuture<*>? = null

    val launch: Unit by lazy {
        checkWorkTask =
            EXTRA_THREAD_POOL.scheduleWithFixedDelay(
                LRunnable {
                    checkWork()
                    tryWork()
                },
                0,
                30,
                TimeUnit.SECONDS,
            )
        GameStatisticsState.addCompletedListener { WorkAccountCoordinator.gameCompleted(it.plan) }
        log.info { "工作时段监听已启动" }
    }

    /**
     * 执行工作时间段结束后的操作
     */
    fun finishWork(operates: Set<OperateEnum>, revision: Long) {
        if (operates.isEmpty()) return

        fun canFinish() = cannotWork() && PauseStatus.work.isWaiting(revision)
        if (!canFinish()) return

        val completion = WorkCompletion(operates) { !Thread.currentThread().isInterrupted && canFinish() }
        val countdownEnded = CompletableFuture<Unit>()
        val future = go {
            completion.run(
                onCountdown = { if (it == 0) countdownEnded.complete(Unit) },
                waitSecond = { TimeUnit.SECONDS.sleep(1) },
                execute = { if (!it.execute()) log.error { it.value + "执行失败" } },
                onFailure = { operation, error -> log.error(error) { operation.value + "执行失败" } },
            )
        }
        val operationName = operates.map { it.value }
        val text = "${WorkCompletion.COUNTDOWN_SECONDS}秒后执行：$operationName"
        log.info { "工作时间段结束，$text" }
        runUI {
            if (countdownEnded.isDone || !canFinish()) return@runUI
            val alert = WindowUtil.createAlert(
                text, null, {
                    completion.cancel()
                    future.cancel(true)
                }, null, WindowUtil.getStage(WindowEnum.MAIN), "阻止"
            )
            alert.show()
            countdownEnded.thenRun { runUI { alert.hide() } }
        }
    }

    var isDuringWorkDate = false

    /**
     * 是否处于工作中
     */
    val working: Boolean get() = PauseStatus.work.working

    val workingProperty get() = PauseStatus.work.workProperty

    /**
     * 当前工作规则
     */
    private var currentWorkRule: WorkRule? = null

    var closestWorkRule: WorkRule? = null
        private set

    fun addWorkStatusListener(listener: ChangeListener<Boolean>) {
        PauseStatus.work.workTransitionProperty.addListener(listener)
    }

    fun removeWorkStatusListener(listener: ChangeListener<Boolean>) {
        PauseStatus.work.workTransitionProperty.removeListener(listener)
    }

    fun canWork(): Boolean {
        return WorkRuleStatus.scheduleSnapshot().current(LocalDateTime.now()) != null
    }

    fun cannotWork(): Boolean = !canWork()

    fun tryWork() {
        WorkAccountCoordinator.request()
    }

    fun getActiveWorkRule(): WorkRule? = WorkSchedule.current(
        WorkRuleStatus.readOnlyWorkRuleSet(),
        WorkRuleStatus.readOnlyWorkRuleSetting(),
        LocalDateTime.now(),
    )

    /**
     * 获取今天所有启用的工作规则
     * @return 返回今天所有启用的WorkRule列表
     */
    fun getTodayWorkRules(): List<WorkRule> {
        val readOnlyWorkRuleSetting = WorkRuleStatus.readOnlyWorkRuleSetting()
        val dayIndex = LocalDate.now().dayOfWeek.value - 1
        if (dayIndex >= readOnlyWorkRuleSetting.size) return emptyList()

        val id = readOnlyWorkRuleSetting[dayIndex]
        return WorkRuleStatus.readOnlyWorkRuleSet().toList().find { it.id == id }?.let { ruleSet ->
            ruleSet.getRules().filter { it.enable }
        } ?: emptyList()
    }

    /**
     * 检查是否有紧接着的下一个工作时间段
     * @param currentEndTime 当前工作时间段的结束时间
     * @return true如果有紧接着的工作时间段，false如果没有
     */
    private fun hasImmediateNextWorkPeriod(currentEndTime: LocalTime): Boolean {
        val readOnlyWorkRuleSetting = WorkRuleStatus.readOnlyWorkRuleSetting()
        val dayIndex = LocalDate.now().dayOfWeek.value - 1
        if (dayIndex >= readOnlyWorkRuleSetting.size) return false

        val id = readOnlyWorkRuleSetting[dayIndex]
        return WorkRuleStatus.readOnlyWorkRuleSet().toList().find { it.id == id }?.let { ruleSet ->
            val rules = ruleSet.getRules().filter { it.enable }

            // 检查是否有在当前结束时间后立即开始的工作时间段
            rules.any { rule ->
                val workTime = rule.workTime
                val startTime = workTime.parseStartTime()?.withSecond(0) ?: return@any false
                // 允许少量时间间隔（比如1分钟内）认为是连续的
                val timeDiff = startTime.toSecondOfDay() - currentEndTime.toSecondOfDay()
                timeDiff in 0..60 // 60秒内的间隔认为是连续的
            }
        } ?: false
    }

    @Synchronized
    fun checkWork() {
        var canWork = false
        var closestWorkRule: WorkRule? = null

        val readOnlyWorkRuleSetting = WorkRuleStatus.readOnlyWorkRuleSetting()
        val dayIndex = LocalDate.now().dayOfWeek.value - 1
        if (dayIndex >= readOnlyWorkRuleSetting.size) {
            isDuringWorkDate = false
            currentWorkRule = null
            prevClosestWorkRule = null
            return
        }

        val id = readOnlyWorkRuleSetting[dayIndex]
        WorkRuleStatus.readOnlyWorkRuleSet().toList().find { it.id == id }?.let { ruleSet ->
            val rules = ruleSet.getRules().filter { it.enable } // 只处理启用的规则
            val nowTime = LocalTime.now()
            val nowSecondOfDay = nowTime.toSecondOfDay()

            var minDiffSec: Int = Int.MAX_VALUE

            // 重置当前工作规则
            currentWorkRule = null

            for (rule in rules) {
                val workTime = rule.workTime
                val startTime = workTime.parseStartTime()?.withSecond(0) ?: continue
                val endTime = workTime.parseEndTime()?.withSecond(59) ?: continue

                // 检查时间有效性
                if (startTime > endTime) {
                    log.warn { "工作规则无效：开始时间 $startTime 晚于结束时间 $endTime" }
                    continue
                }

                if (nowTime in startTime..endTime) {
                    canWork = true
                    closestWorkRule = rule
                    currentWorkRule = rule // 设置当前工作规则
                    this.closestWorkRule = rule
                    break
                } else {
                    // 找出最近刚结束的工作时间段（用于执行收尾操作）
                    val diffSec = nowSecondOfDay - endTime.toSecondOfDay()
                    if (diffSec in 1 until minDiffSec) {
                        minDiffSec = diffSec
                        closestWorkRule = rule
                    }
                }
            }
        }

        isDuringWorkDate = canWork
        prevClosestWorkRule = closestWorkRule

        // 调试日志
        if (!canWork && prevClosestWorkRule != null) {
            log.debug { "当前不在工作时间，最近结束的工作时间段：${prevClosestWorkRule?.workTime}" }
        }
    }

    var prevClosestWorkRule: WorkRule? = null
        private set

    fun cannotWorkLog() {
        val context = "现在是下班时间 🌜"
        SystemUtil.notice(context)
        log.info { context }
    }

    /**
     * 获取下一次可工作的时间
     * @return 距离下一次工作时间的秒数，如果没有找到返回-1L，如果当前正在工作返回0L
     */
    fun getSecondsUntilNextWorkPeriod(): Long {
        if (working) return 0L

        val readOnlyWorkRuleSetting = WorkRuleStatus.readOnlyWorkRuleSetting()
        val currentDayIndex = LocalDate.now().dayOfWeek.value - 1
        if (currentDayIndex >= readOnlyWorkRuleSetting.size) return -1L

        // 先检查今天剩余的工作时间
        val todaySeconds = getSecondsUntilNextWorkPeriodForDay(currentDayIndex, 0)
        if (todaySeconds > 0) return todaySeconds

        // 检查后续几天的工作时间
        val totalDays = readOnlyWorkRuleSetting.size
        for (dayOffset in 1 until totalDays) {
            val dayIndex = (currentDayIndex + dayOffset) % totalDays
            val seconds = getSecondsUntilNextWorkPeriodForDay(dayIndex, dayOffset)
            if (seconds > 0) return seconds
        }

        return -1L
    }

    /**
     * 获取指定天的下一个工作时间段开始的秒数
     * @param dayIndex 星期索引 (0-6，0为周一)
     * @param dayOffset 天数偏移量 (0为今天，1为明天，以此类推)
     * @return 距离该天最近工作时间开始的秒数，如果没有找到返回-1L
     */
    private fun getSecondsUntilNextWorkPeriodForDay(dayIndex: Int, dayOffset: Int): Long {
        val readOnlyWorkRuleSetting = WorkRuleStatus.readOnlyWorkRuleSetting()
        if (dayIndex >= readOnlyWorkRuleSetting.size) return -1L

        val id = readOnlyWorkRuleSetting[dayIndex]
        return WorkRuleStatus.readOnlyWorkRuleSet().toList().find { it.id == id }?.let { ruleSet ->
            val rules = ruleSet.getRules().filter { it.enable }
            val nowTime = LocalTime.now()
            val nowSecondOfDay = nowTime.toSecondOfDay()

            var minDiffSec: Long = Long.MAX_VALUE

            for (rule in rules) {
                val workTime = rule.workTime
                val startTime = workTime.parseStartTime() ?: continue
                val startSecondOfDay = startTime.toSecondOfDay().toLong()

                val diffSec: Long = if (dayOffset == 0) {
                    // 今天：只考虑未来的时间
                    startSecondOfDay - nowSecondOfDay
                } else {
                    // 其他天：加上天数偏移的秒数
                    startSecondOfDay + dayOffset * 24 * 3600L - nowSecondOfDay
                }

                if (diffSec > 0 && diffSec < minDiffSec) {
                    minDiffSec = diffSec
                }
            }

            if (minDiffSec == Long.MAX_VALUE) -1L else minDiffSec
        } ?: -1L
    }

    /**
     * 获取下一个工作时间段的详细信息
     * @return Pair<WorkRule?, Long> - 工作规则和距离开始的秒数
     */
    fun getNextWorkPeriodInfo(): Pair<WorkRule?, Long> {
        if (working) return Pair(currentWorkRule, 0L)

        val readOnlyWorkRuleSetting = WorkRuleStatus.readOnlyWorkRuleSetting()
        val currentDayIndex = LocalDate.now().dayOfWeek.value - 1
        if (currentDayIndex >= readOnlyWorkRuleSetting.size) return Pair(null, -1L)

        val nowTime = LocalTime.now()
        val nowSecondOfDay = nowTime.toSecondOfDay()

        var nearestRule: WorkRule? = null
        var nearestSeconds: Long = Long.MAX_VALUE

        // 检查所有天的工作时间
        val totalDays = readOnlyWorkRuleSetting.size
        for (dayOffset in 0 until totalDays) {
            val dayIndex = (currentDayIndex + dayOffset) % totalDays
            val id = readOnlyWorkRuleSetting[dayIndex]

            WorkRuleStatus.readOnlyWorkRuleSet().toList().find { it.id == id }?.let { ruleSet ->
                val rules = ruleSet.getRules().filter { it.enable }

                for (rule in rules) {
                    val workTime = rule.workTime
                    val startTime = workTime.parseStartTime() ?: continue
                    val startSecondOfDay = startTime.toSecondOfDay().toLong()

                    val diffSec: Long = if (dayOffset == 0) {
                        startSecondOfDay - nowSecondOfDay
                    } else {
                        startSecondOfDay + dayOffset * 24 * 3600L - nowSecondOfDay
                    }

                    if (diffSec > 0 && diffSec < nearestSeconds) {
                        nearestSeconds = diffSec
                        nearestRule = rule
                    }
                }
            }
        }

        return if (nearestSeconds == Long.MAX_VALUE) {
            Pair(null, -1L)
        } else {
            Pair(nearestRule, nearestSeconds)
        }
    }
}
