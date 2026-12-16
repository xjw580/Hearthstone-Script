package club.xiaojiawei.hs.host

import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.*

/**
 * 以分钟为单位的工作时段
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class WorkTime(start: LocalTime?, end: LocalTime?) {
    val start: LocalTime? = start?.truncatedTo(ChronoUnit.MINUTES)
    val end: LocalTime? = end?.truncatedTo(ChronoUnit.MINUTES)
}

/**
 * 已发布的工作规则，一个实例标识一次规则发布
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class WorkRule<A : Any, O : Any>(
    val enable: Boolean,
    val workTime: WorkTime,
    val account: A? = null,
    val runMode: RunModeEnum? = null,
    val strategyId: String? = null,
    deckPos: Set<Int>? = null,
    operates: Set<O> = emptySet(),
) {
    val deckPos: Set<Int>? = deckPos?.let { Collections.unmodifiableSet(LinkedHashSet(it)) }
    val operates: Set<O> = Collections.unmodifiableSet(LinkedHashSet(operates))

    fun accountOr(global: A?): A? = account ?: global

    fun copy(
        enable: Boolean = this.enable,
        workTime: WorkTime = this.workTime,
        account: A? = this.account,
        runMode: RunModeEnum? = this.runMode,
        strategyId: String? = this.strategyId,
        deckPos: Set<Int>? = this.deckPos,
        operates: Set<O> = this.operates,
    ) = WorkRule(enable, workTime, account, runMode, strategyId, deckPos, operates)
}

/**
 * 按优先顺序保存的工作规则集
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class WorkRuleSet<A : Any, O : Any>(val id: String, val name: String, rules: List<WorkRule<A, O>>) {
    val rules: List<WorkRule<A, O>> = Collections.unmodifiableList(ArrayList(rules))
}

/**
 * 工作时段变化后的交接操作
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
enum class WorkHandoffEnum {
    KEEP_RULE,
    WAIT_FOR_GAME,
    APPLY_RULE,
    CANCEL_MATCHING,
    WAIT,
    PREPARE_RULE,
}

/**
 * 按周选取工作规则并判断规则交接
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
object WorkSchedule {
    fun <S : Any> strategyModeConflict(
        rule: WorkRule<*, *>,
        globalMode: RunModeEnum?,
        globalStrategyId: String?,
        findStrategy: (String) -> S?,
        strategyName: (S) -> String,
        supports: (S, RunModeEnum) -> Boolean,
    ): String? {
        if (!rule.enable) return null
        val mode = rule.runMode ?: globalMode ?: return null
        val key = rule.strategyId ?: globalStrategyId ?: return null
        val strategy = key.takeIf { it.isNotBlank() }?.let(findStrategy) ?: return null
        return if (supports(strategy, mode)) null else "策略「${strategyName(strategy)}」不支持模式「${mode.comment}」"
    }

    fun <A : Any, O : Any> current(
        sets: List<WorkRuleSet<A, O>>,
        days: List<String>,
        now: LocalDateTime,
    ): WorkRule<A, O>? {
        val setId = days.getOrNull(now.dayOfWeek.value - 1) ?: return null
        val minute = now.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        return sets.find { it.id == setId }?.rules?.firstOrNull { rule ->
            val start = rule.workTime.start
            val end = rule.workTime.end
            rule.enable && start != null && end != null && minute in start..end
        }
    }

    fun <A : Any, O : Any> conflicts(
        sets: List<WorkRuleSet<A, O>>,
        global: A?,
        identity: (A) -> Any = { it },
    ): List<String> = buildList {
        for (set in sets) {
            val enabled = set.rules.withIndex().filter { it.value.enable }
            for ((position, left) in enabled.withIndex()) {
                val start = left.value.workTime.start ?: continue
                val end = left.value.workTime.end ?: continue
                if (start > end) {
                    add("${set.name} 第${left.index + 1}条：跨午夜请拆成两条规则")
                    continue
                }
                for (right in enabled.drop(position + 1)) {
                    val otherStart = right.value.workTime.start ?: continue
                    val otherEnd = right.value.workTime.end ?: continue
                    if (start <= otherEnd && otherStart <= end &&
                        left.value.accountOr(global)?.let(identity) != right.value.accountOr(global)?.let(identity)
                    ) {
                        add("${set.name} 第${left.index + 1}、${right.index + 1}条：不同账号的时间段重叠（包含结束分钟）")
                    }
                }
            }
        }
    }

    fun handoff(
        currentRule: WorkRule<*, *>?,
        nextRule: WorkRule<*, *>?,
        sameAccount: Boolean,
        inGame: Boolean,
        matching: Boolean,
        restarting: Boolean = false,
    ): WorkHandoffEnum = when {
        restarting -> if (nextRule == null) WorkHandoffEnum.WAIT else WorkHandoffEnum.PREPARE_RULE
        currentRule != null && inGame -> WorkHandoffEnum.WAIT_FOR_GAME
        currentRule != null && nextRule != null && sameAccount -> {
            if (currentRule === nextRule || matching) WorkHandoffEnum.KEEP_RULE else WorkHandoffEnum.APPLY_RULE
        }

        matching -> WorkHandoffEnum.CANCEL_MATCHING
        nextRule == null -> WorkHandoffEnum.WAIT
        else -> WorkHandoffEnum.PREPARE_RULE
    }
}

/**
 * 单局计划所属的工作轮次和规则
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class WorkPlanScope(val revision: Long, val rule: WorkRule<*, *>) {
    fun isCurrent(runtime: WorkRuntime, activeRule: WorkRule<*, *>?): Boolean =
        rule === activeRule && runtime.isWorking(revision)

    fun permitsMatching(
        runtime: WorkRuntime,
        activeRule: WorkRule<*, *>?,
        scheduledRule: WorkRule<*, *>?,
    ): Boolean = rule === activeRule && rule === scheduledRule && runtime.isLobbyAllowed(revision)
}
