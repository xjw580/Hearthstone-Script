package club.xiaojiawei.hs.runtime

/**
 * 区分已加载界面与切换目标。指向当前界面的通知不代表仍在切换。
 * @author 肖嘉威
 * @date 2026/11/26 16:34
 */
class ScreenModeState<T : Any> {
    @Volatile
    var current: T? = null
        private set

    @Volatile
    private var requested: T? = null

    @Volatile
    var revision: Long = 0
        private set
    val pending: T? get() = requested.takeUnless { it == current }

    @Synchronized
    fun entered(mode: T?) {
        if (current != mode) revision++
        current = mode
        requested = null
    }

    @Synchronized
    fun preparing(mode: T?) {
        requested = mode
    }
}

/**
 * 归并页面历史并在来源失效时清除旧页面。
 * @author 肖嘉威
 * @date 2026/12/2 01:42
 */
class ScreenModeHistoryState<T : Any>(
    private val resolvePrevious: (current: T?, incoming: T, previous: T?, observed: T?) -> T?,
) {
    private val state = ScreenModeState<T>()
    val current: T? get() = state.current
    val pending: T? get() = state.pending
    val revision: Long get() = state.revision
    var previous: T? = null
        private set
    var taskRevision: Long = 0
        private set

    fun accept(entered: Boolean, incoming: T, observedPrevious: T?) {
        val beforePending = state.pending
        if (entered) {
            if (state.current != incoming || beforePending != null) taskRevision++
            previous = resolvePrevious(
                state.current,
                incoming,
                previous,
                observedPrevious,
            )
            state.entered(incoming)
        } else {
            state.preparing(incoming)
            if (beforePending != state.pending) taskRevision++
        }
    }

    fun invalidate() {
        previous = null
        if (state.current != null || state.pending != null) taskRevision++
        state.entered(null)
    }
}
