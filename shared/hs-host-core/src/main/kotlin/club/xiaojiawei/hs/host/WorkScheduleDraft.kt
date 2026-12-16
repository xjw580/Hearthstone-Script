package club.xiaojiawei.hs.host

import java.time.DayOfWeek
import java.time.LocalTime
import java.util.*

/**
 * 工作规则集、优先顺序和每周分配的编辑草稿
 * @author 肖嘉威
 * @date 2026/12/2 16:45
 */
class WorkScheduleDraft<A : Any, O : Any>(sets: List<WorkRuleSet<A, O>>, days: List<String>) {
    val sets: List<WorkRuleSet<A, O>> = Collections.unmodifiableList(ArrayList(sets))
    val days: List<String> = Collections.unmodifiableList(ArrayList(days))

    fun addSet(name: String): WorkScheduleDraft<A, O> =
        WorkScheduleDraft(sets + WorkRuleSet(UUID.randomUUID().toString(), name, emptyList()), days)

    fun copySet(id: String, name: String = "副本${sets.size + 1}"): WorkScheduleDraft<A, O> {
        val rules = sets.single { it.id == id }.rules.map { it.copy() }
        return WorkScheduleDraft(sets + WorkRuleSet(UUID.randomUUID().toString(), name, rules), days)
    }

    fun renameSet(id: String, name: String) = changeSet(id) { WorkRuleSet(id, name, it.rules) }

    fun removeSet(id: String): WorkScheduleDraft<A, O> {
        require(id.isNotEmpty() && sets.any { it.id == id }) { "请选择规则集" }
        return WorkScheduleDraft(sets.filterNot { it.id == id }, days.map { if (it == id) "" else it })
    }

    fun moveSet(id: String, offset: Int): WorkScheduleDraft<A, O> {
        require(id.isNotEmpty()) { "休息不能排序" }
        val index = sets.indexOfFirst { it.id == id }
        val ordered = sets.toMutableList().apply { move(this, index, index + offset) }
        return WorkScheduleDraft(ordered, days)
    }

    fun setDay(index: Int, id: String): WorkScheduleDraft<A, O> {
        require(id.isEmpty() || sets.any { it.id == id }) { "周排班引用无效" }
        return WorkScheduleDraft(sets, days.toMutableList().apply { set(index, id) })
    }

    fun setEveryDay(id: String): WorkScheduleDraft<A, O> {
        require(id.isEmpty() || sets.any { it.id == id }) { "周排班引用无效" }
        return WorkScheduleDraft(sets, List(DayOfWeek.entries.size) { id })
    }

    fun addRule(id: String, rule: WorkRule<A, O>) = changeRules(id) { add(rule) }

    fun copyRule(id: String, index: Int) = changeRules(id) { add(get(index).copy()) }

    fun updateRule(id: String, index: Int, rule: WorkRule<A, O>) = changeRules(id) { set(index, rule) }

    fun removeRule(id: String, index: Int) = changeRules(id) { removeAt(index) }

    fun moveRule(id: String, index: Int, offset: Int) = changeRules(id) { move(this, index, index + offset) }

    private fun changeRules(id: String, edit: MutableList<WorkRule<A, O>>.() -> Unit) = changeSet(id) {
        WorkRuleSet(id, it.name, it.rules.toMutableList().apply(edit))
    }

    private fun changeSet(
        id: String,
        edit: (WorkRuleSet<A, O>) -> WorkRuleSet<A, O>,
    ): WorkScheduleDraft<A, O> {
        require(id.isNotEmpty()) { "休息不能编辑" }
        val index = sets.indexOfFirst { it.id == id }
        return WorkScheduleDraft(sets.toMutableList().apply { set(index, edit(get(index))) }, days)
    }

    companion object {
        fun <T> move(items: MutableList<T>, from: Int, to: Int) {
            require(from in items.indices && to in items.indices) { "排序位置无效" }
            if (from != to) items.add(to, items.removeAt(from))
        }

        fun <A : Any, O : Any> allDayRule(operates: Set<O>): WorkRule<A, O> =
            WorkRule(true, WorkTime(LocalTime.MIDNIGHT, LocalTime.of(23, 59)), operates = operates)

        fun <A : Any, O : Any> presets(
            operates: Set<O>,
            firstId: String = "presets-one",
            secondId: String = "presets-two",
        ): WorkScheduleDraft<A, O> {
            fun inactive(start: String, end: String) = WorkRule<A, O>(
                false, WorkTime(LocalTime.parse(start), LocalTime.parse(end)), operates = operates,
            )

            val first = WorkRuleSet(
                firstId, "预设1",
                listOf(
                    allDayRule<A, O>(operates), inactive("00:00", "06:30"),
                    inactive("12:30", "13:50"), inactive("20:00", "23:59"),
                ),
            )
            val second = WorkRuleSet(
                secondId, "预设2",
                listOf(
                    allDayRule<A, O>(operates), inactive("00:00", "08:00"), inactive("18:00", "23:59"),
                ),
            )
            return WorkScheduleDraft(listOf(first, second), List(DayOfWeek.entries.size) { first.id })
        }
    }
}
