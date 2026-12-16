package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.log.*

/**
 * 已就绪的选择候选、强化及触发来源。
 * @author 肖嘉威
 * @date 2026/11/17 19:52
 */
class ChoiceContext internal constructor(
    private val context: DecisionContext,
    private val ready: ChoiceView.Preparation.Ready,
) {
    /**
     * 当前选择请求的快照。
     */
    val offer: ChoiceSnapshot get() = ready.offer

    /**
     * 本次请求是否要求从酒馆饰品候选中选择一项。
     */
    val isTrinketSelection: Boolean get() = ready.isTrinketSelection

    /**
     * 当前候选是否为时空扭曲酒馆的货架。通过 choose 购买一件商品或离开。
     */
    val isTimewarpedTavern: Boolean get() = context.choice.isTimewarpedTavern

    /**
     * 可以选择的候选实体。
     */
    val candidates: EntityList get() = ready.candidates

    /**
     * 候选实体及其对应的选择位置。
     */
    val candidateSlots: List<ChoiceView.Candidate> get() = ready.candidateSlots

    /**
     * 本次请求要求选择的最少数量。
     */
    val minChoices: Int get() = ready.minChoices

    /**
     * 本次请求允许选择的最多数量。
     */
    val maxChoices: Int get() = ready.maxChoices

    /**
     * 选择协议指定的直接来源；协议未提供时为 null。
     */
    val source: EntitySnapshot? = context.choice.source

    /**
     * 同纪元完整历史中沿任务父链找到的发起牌；链缺失或身份已变化时为 null。
     */
    val origin: EntitySnapshot? by lazy { findOrigin() }

    /**
     * 选择一个候选实体并生成绑定当前观测的动作。
     */
    fun choose(card: EntitySnapshot): Decision.Action = context.action(ready.choose(card))

    /**
     * 选择多个候选实体并生成绑定当前观测的动作；数量须符合请求范围。
     */
    fun choose(cards: Iterable<EntitySnapshot>): Decision.Action = context.action(ready.choose(cards))

    /**
     * 在完整的时间线单选请求中选择指定时间线。
     */
    fun chooseTimeline(timeline: TimelineChoiceEnum): Decision.Action {
        require(context.choice.isTimelineChoice && minChoices == 1 && maxChoices == 1) { "当前请求不是完整的时间线单选" }
        return choose(candidates.single { it.timelineChoice == timeline })
    }

    private fun findOrigin(): EntitySnapshot? {
        val sourceId = source?.id ?: return null
        val taskId = offer.metadata.taskList ?: return null
        val history = context.observation.history
        val version = context.snapshot.version
        if (history.cursor.sessionId != version.sessionId || history.cursor.epoch != version.epoch ||
            history.completeness != HistoryCompletenessEnum.COMPLETE
        ) return null
        val interval = history.eventsSince(history.cursor.copy(index = 0)) as? EventInterval.Available ?: return null
        val plays = history.plays.associateBy { it.eventCursor }
        val parents = mutableMapOf<Int, Int?>()
        val sources = mutableMapOf<Int, MutableSet<Int>>()
        val taskPlays = mutableMapOf<Int, MutableList<CardPlayRecord>>()
        var current: Int? = null
        for (entry in interval.events) {
            when (val event = entry.protocol) {
                is ProtocolEvent.TaskListStarted -> {
                    current = event.taskList
                    // 父任务属于任务片段元数据，不能用实体 CREATOR 代替本次效果的因果关系。
                    parents[event.taskList] = PARENT.find(event.record.rawLine)?.groupValues?.get(1)?.toIntOrNull()
                }

                is ProtocolEvent.TaskListEnded -> if (current == event.taskList) current = null
                is ProtocolEvent.BlockStarted -> current?.let { task ->
                    event.entity?.entityId?.let { sources.getOrPut(task, ::linkedSetOf).add(it) }
                    plays[entry.cursor]?.let { taskPlays.getOrPut(task, ::mutableListOf).add(it) }
                }

                else -> Unit
            }
        }
        if (sourceId !in sources[taskId].orEmpty()) return null
        var task: Int? = taskId
        val visited = mutableSetOf<Int>()
        while (task != null && task > 0 && visited.add(task)) {
            val recorded = taskPlays[task].orEmpty()
            if (recorded.isNotEmpty()) {
                val play = recorded.singleOrNull() ?: return null
                return context.entity(play.entityId)
                    ?.takeIf { !play.cardId.isNullOrBlank() && it.cardId == play.cardId }
            }
            task = parents[task]
        }
        return null
    }

    private companion object {
        val PARENT = Regex("(?:^|\\s)ParentID=(\\d+)(?=\\s|$)")
    }
}
