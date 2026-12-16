package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.ConcedeSubmission
import java.time.Duration
import java.util.concurrent.CancellationException

/**
 * 管理单次对局恢复的认输提交、终局等待及结算交接。
 * @author 肖嘉威
 * @date 2026/11/28 23:03
 */
class GameplayRecoveryFlow(
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    @Volatile
    private var cancelled = false
    private var submitting = false

    @Synchronized
    fun cancelBeforeConcede(): Boolean {
        if (submitting) return false
        cancelled = true
        return true
    }

    fun cancel() {
        cancelled = true
    }

    fun run(
        isCurrent: () -> Boolean,
        ended: (() -> Boolean)?,
        concede: (checkPlaying: () -> Unit, beforeSubmit: () -> Unit) -> Unit,
        settle: (active: () -> Boolean, checkCurrent: () -> Unit, deadline: Long?) -> Unit,
    ) {
        fun active() = !cancelled && isCurrent()
        fun checkCurrent() {
            if (!active() || Thread.currentThread().isInterrupted) throw CancellationException("对局恢复已取消")
        }

        val giveUpAt = nanoTime() + ConcedeSubmission.timeout.toNanos()
        fun checkPlaying() {
            checkCurrent()
            if (ended?.invoke() == true) throw AlreadyEnded()
            check(nanoTime() < giveUpAt) { "等待投降超时" }
        }

        checkCurrent()
        if (ended != null && !ended() && synchronized(this) { !submitting }) {
            checkCurrent()
            try {
                concede(::checkPlaying) {
                    synchronized(this) {
                        checkPlaying()
                        check(!submitting) { "当前恢复已提交认输" }
                        submitting = true
                    }
                }
            } catch (_: AlreadyEnded) {
                // 对局已结束，直接处理结算。
            }
        }
        while (ended != null && !ended()) {
            checkCurrent()
            check(nanoTime() < giveUpAt) { "等待投降超时" }
            sleep(100)
        }
        val deadline = if (ended != null) nanoTime() + Duration.ofSeconds(30).toNanos() else null
        checkCurrent()
        settle(::active, ::checkCurrent, deadline)
    }

    private class AlreadyEnded : Exception()

    companion object {
        fun waitForSettlement(
            active: () -> Boolean,
            checkCurrent: () -> Unit,
            deadline: Long?,
            tick: () -> Boolean,
            nanoTime: () -> Long = System::nanoTime,
            sleep: (Long) -> Unit = Thread::sleep,
        ) {
            while (active()) {
                checkCurrent()
                check(deadline == null || nanoTime() < deadline) { "对局已结束，等待结算或返回大厅超时" }
                if (!tick() || !active()) return
                sleep(1_000)
            }
        }
    }
}
