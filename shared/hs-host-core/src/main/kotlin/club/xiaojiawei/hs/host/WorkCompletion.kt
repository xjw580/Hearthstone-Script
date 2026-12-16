package club.xiaojiawei.hs.host

import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一次工作时段结束后的倒计时与操作执行
 * @author 肖嘉威
 * @date 2026/12/2 16:44
 */
class WorkCompletion(operations: Collection<OperateEnum>, private val isCurrent: () -> Boolean) {
    @PublishedApi
    internal val operations = operations.toList()

    @PublishedApi
    internal val started = AtomicBoolean()

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    @PublishedApi
    internal fun canRun() = !cancelled && isCurrent()

    /**
     * 每秒报告剩余时间，倒计时结束或中止时报告零。按传入顺序执行仍然有效的操作。
     */
    inline fun run(
        onCountdown: (Int) -> Unit,
        waitSecond: () -> Unit,
        execute: (OperateEnum) -> Unit,
        onFailure: (OperateEnum, Exception) -> Unit,
    ) {
        if (operations.isEmpty() || !started.compareAndSet(false, true)) return
        try {
            for (remaining in COUNTDOWN_SECONDS downTo 1) {
                if (!canRun()) return
                onCountdown(remaining)
                waitSecond()
            }
        } finally {
            onCountdown(0)
        }
        for (operation in operations) {
            if (!canRun()) return
            try {
                execute(operation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                onFailure(operation, e)
            }
        }
    }

    companion object {
        const val COUNTDOWN_SECONDS = 10
    }
}
