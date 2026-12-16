package club.xiaojiawei.hs.app.service

import java.time.Instant

/**
 * 游戏窗口响应与恢复画面的状态
 * @author 肖嘉威
 * @date 2026/11/19 21:08
 */
internal class GameResponseMonitor(
    private val nanoTime: () -> Long = System::nanoTime,
    private val now: () -> Instant = Instant::now,
) {
    enum class StateEnum { UNKNOWN, WAITING, RECOVERING, RESPONSIVE, TIMED_OUT }
    enum class ProbeEnum { RESPONSIVE, TIMEOUT, CLOSED, FAILED }

    data class Window(val handle: Long, val pid: Int, val startedAt: Instant?)
    data class Snapshot(
        val window: Window? = null,
        val generation: Long = 0,
        val windowGeneration: Long = 0,
        val state: StateEnum = StateEnum.UNKNOWN,
        val resumeAt: Instant? = null,
        val checkedAt: Long? = null,
        val error: Int? = null,
    ) {
        val canCapture: Boolean get() = state == StateEnum.RECOVERING || state == StateEnum.RESPONSIVE
        val canInput: Boolean get() = state == StateEnum.RESPONSIVE
    }

    @Volatile
    var snapshot = Snapshot()
        private set
    private var failedAt: Long? = null
    private var successes = 0

    @Synchronized
    fun select(window: Window?): Snapshot {
        if (snapshot.window != window) {
            snapshot = Snapshot(window, snapshot.generation + 1, snapshot.windowGeneration + 1)
            failedAt = null
            successes = 0
        }
        return snapshot
    }

    @Synchronized
    fun record(expected: Snapshot, result: ProbeEnum, restartAfterMillis: Long, error: Int? = null): Snapshot {
        if (snapshot.window == null || expected.generation != snapshot.generation ||
            expected.windowGeneration != snapshot.windowGeneration || snapshot.state == StateEnum.TIMED_OUT
        ) return snapshot
        val time = nanoTime()
        if (result == ProbeEnum.CLOSED) return select(null)
        if (result == ProbeEnum.RESPONSIVE) {
            failedAt = null
            successes++
            snapshot = if (successes >= 2 && !snapshot.canCapture) {
                snapshot.copy(state = StateEnum.RECOVERING, resumeAt = now(), checkedAt = time, error = null)
            } else snapshot.copy(checkedAt = time, error = null)
        } else {
            successes = 0
            val began = if (result == ProbeEnum.TIMEOUT) failedAt ?: time else null
            failedAt = began
            val expired = began != null && restartAfterMillis > 0 &&
                    time - began >= restartAfterMillis * 1_000_000L
            snapshot = snapshot.copy(
                generation = snapshot.generation + if (snapshot.canCapture) 1 else 0,
                state = if (expired) StateEnum.TIMED_OUT else StateEnum.WAITING,
                resumeAt = null, checkedAt = time, error = error,
            )
        }
        return snapshot
    }

    @Synchronized
    fun frameReady(generation: Long) {
        if (snapshot.generation == generation && snapshot.state == StateEnum.RECOVERING)
            snapshot = snapshot.copy(state = StateEnum.RESPONSIVE)
    }

    @Synchronized
    fun invalidate() {
        snapshot = Snapshot(generation = snapshot.generation + 1, windowGeneration = snapshot.windowGeneration + 1)
        failedAt = null
        successes = 0
    }
}
