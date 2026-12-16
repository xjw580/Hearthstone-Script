package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.*

/**
 * 归并炉石界面日志，追平历史后发布页面切换。
 * @author 肖嘉威
 * @date 2026/12/2 09:37
 */
class ScreenLogHistory(private val transitions: ScreenModeLog? = null) {
    private val state = ScreenModeHistoryState<GameScreenEnum>(ModeNavigation::previous)
    val current get() = state.current
    val pending get() = state.pending
    private var reporting = false

    fun snapshot() = PageNavigationScreen(
        current?.name, pending?.name, state.revision, state.previous?.name, state.taskRevision,
    )

    fun accept(
        line: String,
        live: Boolean = false,
        publish: (entered: Boolean) -> Unit = {},
    ): Boolean {
        val records = ScreenModeFields.parse(line)
        for (record in records) {
            accept(record)
            if (reporting && live) {
                if (record.current) ScreenModeLog.checkDelay(line)
                transitions?.preparing(pending)
                publish(record.current)
            }
        }
        return records.isNotEmpty()
    }

    private fun accept(record: ScreenModeFields) {
        val mode = GameScreenEnum.parse(record.mode) ?: GameScreenEnum.UNKNOW
        state.accept(record.current, mode, record.previous?.let(GameScreenEnum::parse))
    }

    fun caughtUp(publish: (entered: Boolean) -> Unit = {}) {
        if (reporting) return
        reporting = true
        val target = pending
        transitions?.preparing(target)
        if (target != null || current != null) publish(target == null)
    }

    fun stopReporting() {
        reporting = false
        transitions?.preparing(null)
    }

    fun invalidate() {
        transitions?.reset(reporting && current != null)
        reporting = false
        state.invalidate()
    }

    fun restore(history: ScreenLogHistory) {
        history.current?.let { state.accept(true, it, history.state.previous) }
        history.pending?.let { state.accept(false, it, null) }
    }

    companion object {
        fun restore(disk: List<String>, input: Sequence<String>): ScreenLogHistory {
            val history = ScreenLogHistory()
            disk.forEach { history.accept(it) }
            if (disk.isEmpty()) {
                input.forEach { history.accept(it) }
            } else {
                val recorded = disk.toHashSet()
                val tail = mutableListOf<ScreenModeFields>()
                for (line in input) {
                    // 完整行包含游戏时间戳，只补入最后一个重叠点之后的界面记录。
                    if (line in recorded) tail.clear() else tail.addAll(ScreenModeFields.parse(line))
                }
                tail.forEach(history::accept)
            }
            return history
        }
    }
}
