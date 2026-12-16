package club.xiaojiawei.hs.host

/**
 * 工作意图、轮次及输入许可
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class WorkRuntime {
    private enum class PhaseEnum { PAUSED, WAITING, WORKING }

    private data class State(
        val phase: PhaseEnum,
        val revision: Long,
        val lobbyAllowed: Boolean = false,
        val strategyAllowed: Boolean = false,
    )

    @Volatile
    private var state = State(PhaseEnum.PAUSED, 0)

    val paused get() = state.phase == PhaseEnum.PAUSED
    val working get() = state.phase == PhaseEnum.WORKING
    val revision get() = state.revision
    val lobbyAllowed get() = state.lobbyAllowed
    val strategyAllowed get() = state.strategyAllowed

    @Synchronized
    fun nextRevision(): Long {
        state = State(state.phase, state.revision + 1)
        return state.revision
    }

    @Synchronized
    fun invalidatePendingWork(hasActiveRule: Boolean): Boolean {
        if (working && hasActiveRule) return false
        nextRevision()
        return true
    }

    fun isWorking(attempt: Long): Boolean = state.let { it.revision == attempt && it.phase == PhaseEnum.WORKING }

    fun isWaiting(attempt: Long): Boolean = state.let { it.revision == attempt && it.phase == PhaseEnum.WAITING }

    fun isLobbyAllowed(attempt: Long): Boolean = state.let { it.revision == attempt && it.lobbyAllowed }

    fun isStrategyAllowed(attempt: Long): Boolean = state.let { it.revision == attempt && it.strategyAllowed }

    @Synchronized
    fun setPaused(value: Boolean, expected: Long? = null): Boolean {
        if (paused == value || (expected != null && revision != expected)) return false
        state = if (value) State(PhaseEnum.PAUSED, revision + 1) else State(PhaseEnum.WAITING, revision)
        return true
    }

    @Synchronized
    fun startWorking(attempt: Long): Boolean {
        if (revision != attempt || paused) return false
        state = state.copy(phase = PhaseEnum.WORKING)
        return true
    }

    @Synchronized
    fun stopWorking(attempt: Long): Long? {
        if (revision != attempt || paused) return null
        state = State(PhaseEnum.WAITING, revision + 1)
        return state.revision
    }

    @Synchronized
    fun setLobbyAllowed(attempt: Long, allowed: Boolean): Boolean {
        if (!isWorking(attempt)) return false
        state = state.copy(lobbyAllowed = allowed, strategyAllowed = allowed && state.strategyAllowed)
        return true
    }

    @Synchronized
    fun setStrategyAllowed(attempt: Long, allowed: Boolean): Boolean {
        if (!isWorking(attempt) || allowed && !state.lobbyAllowed) return false
        state = state.copy(strategyAllowed = allowed)
        return true
    }
}
