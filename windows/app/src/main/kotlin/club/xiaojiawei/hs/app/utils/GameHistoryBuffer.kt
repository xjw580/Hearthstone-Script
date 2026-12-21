package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.api.OptionsSnapshot
import club.xiaojiawei.hs.log.EntityReference
import club.xiaojiawei.hs.log.ProtocolEvent
import club.xiaojiawei.hs.replay.ReplayFrame

/**
 * 按条数和估算内存限制实时对局历史
 * @author 肖嘉威
 * @date 2026/11/17 23:07
 */
internal class GameHistoryBuffer(
    private val maxFrames: Int = 200,
    private val maxEstimatedBytes: Long = 32L * 1024 * 1024,
) : AbstractList<ReplayFrame>() {
    private class Entry(val frame: ReplayFrame, val bytes: Long)

    private val entries = ArrayList<Entry>()

    /**
     * 逐帧累加的结构估算值；共享对象按重复持有计量，不代表 JVM 实际堆占用。
     */
    var estimatedBytes: Long = 0
        private set

    override val size: Int get() = entries.size

    init {
        require(maxFrames > 0)
        require(maxEstimatedBytes > 0)
    }

    override fun get(index: Int): ReplayFrame = entries[index].frame

    fun add(frame: ReplayFrame): Boolean {
        val weight = estimate(frame)
        if (weight > maxEstimatedBytes) return false
        while (entries.size >= maxFrames || estimatedBytes > maxEstimatedBytes - weight) {
            estimatedBytes -= entries.removeAt(0).bytes
        }
        entries += Entry(frame, weight)
        estimatedBytes += weight
        return true
    }

    fun clear() {
        entries.clear()
        estimatedBytes = 0
    }

    private fun estimate(frame: ReplayFrame): Long {
        val snapshot = frame.snapshot
        var bytes = 320L + text(snapshot.version.sessionId) + text(snapshot.step) + text(snapshot.gameType)
        bytes += snapshot.entities.values.sumOf { entity ->
            160L + text(entity.cardId) + text(entity.name) + tags(entity.tags)
        }
        bytes += snapshot.choices.values.sumOf { choice ->
            192L + 24L * (choice.offeredEntityIds.size + choice.chosenEntityIds.size) +
                    text(choice.metadata.rawType) + text(choice.metadata.rawSource)
        }
        bytes += 96L + text(snapshot.options.version?.sessionId)
        bytes += snapshot.options.options.sumOf { option ->
            112L + text(option.type) + text(option.rawEntity) + text(option.error) + text(option.errorParam) +
                    option.targets.sumOf(::target) + option.subOptions.sumOf { sub ->
                96L + text(sub.rawEntity) + text(sub.error) + text(sub.errorParam) + sub.targets.sumOf(::target)
            }
        }
        bytes += frame.diagnostics.sumOf { 8L + text(it) }
        bytes += frame.entityIds.size * 48L
        bytes += frame.events.sumOf { event ->
            val record = event.record()
            144L + text(record.source) + text(record.rawLine) + when (event) {
                is ProtocolEvent.GameCreated, is ProtocolEvent.TimelineResetObserved,
                is ProtocolEvent.BlockEnded, is ProtocolEvent.ChoiceVisibilityChanged,
                is ProtocolEvent.TaskListStarted, is ProtocolEvent.TaskListEnded,
                is ProtocolEvent.OptionsStarted, is ProtocolEvent.OptionSent, is ProtocolEvent.ActionResponse -> 0L

                is ProtocolEvent.GameTypeObserved -> text(event.gameType)
                is ProtocolEvent.EntityUpsert -> text(event.cardId) + text(event.name) +
                        tags(event.tags) + tags(event.descriptorTags)

                is ProtocolEvent.TagChanged -> reference(event.entity) + text(event.tag) + text(event.value)
                is ProtocolEvent.DamageObserved -> reference(event.target)
                is ProtocolEvent.EntityHidden -> reference(event.entity) + text(event.zone)
                is ProtocolEvent.BlockStarted -> text(event.type) + reference(event.entity) + reference(event.target) +
                        text(event.triggerKeyword)

                is ProtocolEvent.ChoicesOffered -> text(event.playerName) + reference(event.source) +
                        text(event.choiceType) + 32L + event.entityIds.size * 24L

                is ProtocolEvent.EntitiesChosen -> text(event.playerName) + 32L + event.entityIds.size * 24L
                is ProtocolEvent.PlayerNamed -> text(event.playerName)
                is ProtocolEvent.OptionsOffered -> 32L + event.options.sumOf { option ->
                    112L + text(option.type) + reference(option.entity) + text(option.error) + text(option.errorParam) +
                            option.targets.sumOf(::target) + option.subOptions.sumOf { sub ->
                        96L + reference(sub.entity) + text(sub.error) + text(sub.errorParam) + sub.targets.sumOf(::target)
                    }
                }

                is ProtocolEvent.OptionsInvalidated -> text(event.reason)
            }
        }
        return bytes
    }

    private fun tags(values: Map<String, String>): Long =
        64L + values.entries.sumOf { 64L + text(it.key) + text(it.value) }

    private fun target(value: OptionsSnapshot.Target): Long =
        64L + text(value.rawEntity) + text(value.error) + text(value.errorParam)

    private fun target(value: ProtocolEvent.OptionTarget): Long =
        64L + reference(value.entity) + text(value.error) + text(value.errorParam)

    private fun reference(value: EntityReference?): Long =
        if (value == null) 0L else 40L + text(value.name) + text(value.raw)

    private fun text(value: String?): Long = if (value == null) 0L else 48L + value.length * 2L
}
