package club.xiaojiawei.hs.host

/**
 * 保存已准备的单局计划及其匹配、对局和工作规则交接状态。
 * @author 肖嘉威
 * @date 2026/11/29 00:43
 */
class GamePlanLifecycle<P : Any>(private val runtime: WorkRuntime) {
    class Prepared<P : Any> internal constructor(val scope: WorkPlanScope, val plan: P)

    private enum class PhaseEnum { PREPARED, MATCHING, PLAYING }

    private class State<P : Any>(val prepared: Prepared<P>, val phase: PhaseEnum)

    @Volatile
    private var state: State<P>? = null

    val current: Prepared<P>? get() = state?.prepared
    val ownsMatching: Boolean get() = state?.phase == PhaseEnum.MATCHING

    @Synchronized
    fun reusableInLobby(
        scope: WorkPlanScope,
        allowNewRound: Boolean = false,
        lobbyConfirmed: () -> Boolean,
    ): Prepared<P>? {
        if (!runtime.isLobbyAllowed(scope.revision) || !lobbyConfirmed()) return null
        observeGame(false)
        return reusable(scope, allowNewRound)
    }

    @Synchronized
    fun reusable(scope: WorkPlanScope, allowNewRound: Boolean = false): Prepared<P>? {
        val previous = state ?: return null
        if (previous.phase == PhaseEnum.PLAYING || previous.prepared.scope.rule !== scope.rule ||
            !runtime.isLobbyAllowed(scope.revision)
        ) return null
        if (previous.prepared.scope.revision == scope.revision) return previous.prepared
        if (!allowNewRound) return null
        val prepared = Prepared(scope, previous.prepared.plan)
        state = State(prepared, previous.phase)
        return prepared
    }

    @Synchronized
    fun publish(
        scope: WorkPlanScope,
        plan: P,
        activeRule: WorkRule<*, *>?,
        scheduledRule: WorkRule<*, *>?,
        inGame: Boolean = false,
    ): Prepared<P>? {
        if (inGame || !scope.permitsMatching(runtime, activeRule, scheduledRule)) return null
        if (state?.phase?.let { it != PhaseEnum.PREPARED } == true) return null
        return reusable(scope) ?: Prepared(scope, plan).also { state = State(it, PhaseEnum.PREPARED) }
    }

    @Synchronized
    fun permitsMatching(
        prepared: Prepared<P>, activeRule: WorkRule<*, *>?, scheduledRule: WorkRule<*, *>?, inGame: Boolean,
    ): Boolean = !inGame && state?.phase != PhaseEnum.PLAYING && current === prepared &&
            prepared.scope.permitsMatching(runtime, activeRule, scheduledRule)

    @Synchronized
    fun beginMatching(
        prepared: Prepared<P>, activeRule: WorkRule<*, *>?, scheduledRule: WorkRule<*, *>?, inGame: Boolean,
    ): Boolean {
        if (!permitsMatching(prepared, activeRule, scheduledRule, inGame)) return false
        state = State(prepared, PhaseEnum.MATCHING)
        return true
    }

    @Synchronized
    fun finishMatching(prepared: Prepared<P>, inGame: Boolean): Boolean {
        val previous = state ?: return false
        if (previous.prepared !== prepared || previous.phase != PhaseEnum.MATCHING ||
            prepared.scope.revision != runtime.revision
        ) return false
        state = State(prepared, if (inGame) PhaseEnum.PLAYING else PhaseEnum.PREPARED)
        return !inGame
    }

    @Synchronized
    fun observeGame(inGame: Boolean, ownsQueue: Boolean? = null) {
        val previous = state ?: return
        val phase = when {
            inGame -> PhaseEnum.PLAYING
            previous.phase == PhaseEnum.PLAYING -> null
            ownsQueue == true -> PhaseEnum.MATCHING
            ownsQueue == false -> PhaseEnum.PREPARED
            else -> previous.phase
        }
        if (phase != previous.phase) state = phase?.let { State(previous.prepared, it) }
    }

    @Synchronized
    fun finishGame(plan: P, inGame: Boolean) {
        val previous = state ?: return
        if (previous.prepared.plan !== plan) return
        if (inGame) state = State(previous.prepared, PhaseEnum.PLAYING)
        else state = null
    }

    fun handoff(
        activeRule: WorkRule<*, *>?,
        scheduledRule: WorkRule<*, *>?,
        sameAccount: Boolean,
        inGame: Boolean,
        ownsQueue: Boolean = ownsMatching,
        restarting: Boolean = false,
    ): WorkHandoffEnum = WorkSchedule.handoff(activeRule, scheduledRule, sameAccount, inGame, ownsQueue, restarting)

    @Synchronized
    fun applyHandoff(handoff: WorkHandoffEnum): Boolean {
        if (handoff !in setOf(WorkHandoffEnum.APPLY_RULE, WorkHandoffEnum.PREPARE_RULE, WorkHandoffEnum.WAIT) ||
            state?.phase?.let { it != PhaseEnum.PREPARED } == true
        ) return false
        state = null
        return true
    }

    @Synchronized
    fun pause(inGame: Boolean, ownsQueue: Boolean = ownsMatching) {
        if (inGame || ownsQueue && state?.phase != PhaseEnum.PLAYING) observeGame(inGame, ownsQueue)
        else if (state?.phase != PhaseEnum.PLAYING) state = null
    }

    @Synchronized
    fun clear() {
        state = null
    }
}
