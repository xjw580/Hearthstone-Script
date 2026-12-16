package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.bean.WorkRule
import club.xiaojiawei.hs.app.bean.WorkRuleSet
import club.xiaojiawei.hs.app.bean.WorkTime
import club.xiaojiawei.hs.host.OperateEnum
import club.xiaojiawei.hs.host.WorkRule as HostWorkRule
import club.xiaojiawei.hs.host.WorkRuleSet as HostWorkRuleSet
import club.xiaojiawei.hs.host.WorkSchedule as HostWorkSchedule
import club.xiaojiawei.hs.host.WorkTime as HostWorkTime
import java.time.LocalDateTime

/**
 * 工作规则解析与账号重叠检查
 * @author 肖嘉威
 * @date 2026/11/9 18:59
 */
object WorkSchedule {
    internal class Snapshot(sets: List<WorkRuleSet>, days: List<String>) {
        private val sets = sets.map(WorkRuleSet::toHostRuleSet)
        private val days = days.toList()

        fun current(now: LocalDateTime): HostWorkRule<LoginProfile, OperateEnum>? =
            HostWorkSchedule.current(sets, days, now)

        fun conflicts(now: LocalDateTime, global: LoginProfile?, identity: (LoginProfile) -> Any): List<String> {
            val setId = days.getOrNull(now.dayOfWeek.value - 1)
            return HostWorkSchedule.conflicts(sets.filter { it.id == setId }, global, identity)
        }
    }

    fun current(sets: List<WorkRuleSet>, days: List<String>, now: LocalDateTime): WorkRule? {
        val setId = days.getOrNull(now.dayOfWeek.value - 1) ?: return null
        val set = sets.firstOrNull { it.id == setId } ?: return null
        val hostSet = set.toHostRuleSet()
        val selected = HostWorkSchedule.current(listOf(hostSet), days, now) ?: return null
        return set.getRules()[hostSet.rules.indexOfFirst { it === selected }]
    }

    fun conflicts(
        sets: List<WorkRuleSet>,
        global: LoginProfile?,
        identity: (LoginProfile) -> Any = { it },
    ): List<String> = HostWorkSchedule.conflicts(sets.map(WorkRuleSet::toHostRuleSet), global, identity)
}

internal fun WorkRuleSet.toHostRuleSet() = HostWorkRuleSet(id, getName(), getRules().map(WorkRule::toHostRule))

internal fun WorkRule.toHostRule() = HostWorkRule(
    enable = enable,
    workTime = HostWorkTime(workTime.parseStartTime(), workTime.parseEndTime()),
    account = account,
    runMode = runMode,
    strategyId = strategyId,
    deckPos = deckPos?.toSet(),
    operates = operates.toSet(),
)

internal fun HostWorkRuleSet<LoginProfile, OperateEnum>.toWindowsRuleSet() =
    WorkRuleSet(name, rules.map { it.toWindowsRule() }, id)

internal fun HostWorkRule<LoginProfile, OperateEnum>.toWindowsRule() = WorkRule(
    workTime = WorkTime(workTime.start?.format(WorkTime.pattern), workTime.end?.format(WorkTime.pattern)),
    operates = operates,
    runMode = runMode,
    strategyId = strategyId,
    deckPos = deckPos,
    enable = enable,
).also { it.account = account }
