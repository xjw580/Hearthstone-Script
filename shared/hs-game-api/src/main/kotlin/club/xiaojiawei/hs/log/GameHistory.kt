package club.xiaojiawei.hs.log

/**
 * 截止事件游标的不可变日志历史
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
class GameHistory private constructor(
    val cursor: EventCursor,
    val completeness: HistoryCompletenessEnum,
    private val tail: Node?,
    val plays: List<CardPlayRecord>,
) {
    private class Node(val previous: Node?, val event: HistoryEvent)

    /**
     * 返回起点之后、当前观测截止位置以内的归约事件。
     */
    fun eventsSince(after: EventCursor): EventInterval {
        if (after.sessionId != cursor.sessionId || after.epoch != cursor.epoch)
            return EventInterval.Unavailable("事件游标属于其他会话或纪元")
        if (after.index < 0 || after.index > cursor.index)
            return EventInterval.Unavailable("事件游标超出当前观测范围")
        val result = mutableListOf<HistoryEvent>()
        var node = tail
        while (node != null && node.event.cursor.index > after.index) {
            result.add(node.event)
            node = node.previous
        }
        result.reverse()
        return EventInterval.Available(result, completeness)
    }

    /**
     * 宿主按归约顺序追加事件；已发布的历史不变。
     */
    fun append(
        event: ProtocolEvent,
        receivedOrder: Long?,
        beforeEpoch: Long,
        beforeRevision: Long,
        afterRevision: Long,
        play: CardPlayRecord? = null,
    ): GameHistory {
        val next = cursor.copy(index = cursor.index + 1)
        return GameHistory(
            next, completeness, Node(
                tail,
                HistoryEvent(next, event, receivedOrder, beforeEpoch, beforeRevision, afterRevision)
            ),
            if (play == null) plays else java.util.List.copyOf(plays + play)
        )
    }

    /**
     * 返回使用指定完整性状态的历史视图，不修改原视图。
     */
    fun withCompleteness(value: HistoryCompletenessEnum): GameHistory =
        if (value == completeness) this else GameHistory(cursor, value, tail, plays)

    /**
     * 固定视图按截止游标、完整性及共享链尾判断相等，不遍历事件历史。
     */
    override fun equals(other: Any?): Boolean = other is GameHistory &&
            cursor == other.cursor && completeness == other.completeness && tail === other.tail

    override fun hashCode(): Int = java.util.Objects.hash(cursor, completeness, System.identityHashCode(tail))

    companion object {
        /**
         * 创建指定会话和纪元的空历史。
         */
        fun empty(sessionId: String, epoch: Long, completeness: HistoryCompletenessEnum = HistoryCompletenessEnum.PARTIAL) =
            GameHistory(EventCursor(sessionId, epoch, 0), completeness, null, emptyList())
    }
}

/**
 * 同一日志会话、纪元内的归约事件位置
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
data class EventCursor(val sessionId: String, val epoch: Long, val index: Long)

/**
 * 历史覆盖范围
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
enum class HistoryCompletenessEnum { COMPLETE, PARTIAL, GAPPED }

/**
 * 保留原始协议、来源顺序与归约版本的事件
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
data class HistoryEvent(
    val cursor: EventCursor,
    val protocol: ProtocolEvent,
    val receivedOrder: Long?,
    val beforeEpoch: Long,
    val beforeRevision: Long,
    val afterRevision: Long,
)

/**
 * 出牌发生时的身份与动作关联
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
data class CardPlayRecord(
    val playerId: Int?,
    val entityId: Int,
    val cardId: String?,
    val turn: Int?,
    val eventCursor: EventCursor,
    val source: String,
    val sourceSequence: Long,
)

/**
 * 固定截止位置的事件区间查询结果
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
sealed interface EventInterval {
    /**
     * 可查询的事件区间及其历史完整性。
     */
    class Available(events: List<HistoryEvent>, val completeness: HistoryCompletenessEnum) : EventInterval {
        val events: List<HistoryEvent> = java.util.List.copyOf(events)
    }

    /**
     * 无法查询的事件区间及原因。
     */
    data class Unavailable(val reason: String) : EventInterval
}
