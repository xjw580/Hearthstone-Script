package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.ActionInputRejected
import java.io.Closeable
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 页面请求和对局动作共用的输入通道许可。
 * @author 肖嘉威
 * @date 2026/11/28 22:57
 */
class GameRequestGate {
    private val permit = Semaphore(1, true)

    @Volatile
    var revision = 0L
        private set

    @Volatile
    var recovering = false
        private set

    fun checkAvailable(expected: Long) {
        if (recovering || revision != expected) throw ActionInputRejected(RECOVERY_REJECTION)
    }

    fun acquire(checkCancelled: () -> Unit): Closeable {
        val expected = revision
        acquirePermit {
            checkAvailable(expected)
            checkCancelled()
        }
        return ordinaryHandle(expected) ?: throw ActionInputRejected(RECOVERY_REJECTION)
    }

    /**
     * 先拒绝普通请求，再等待当前输入退出。监听器持有许可直到本次异常流程结束。
     */
    fun acquireRecovery(checkCancelled: () -> Unit): Closeable {
        synchronized(this) {
            check(!recovering)
            recovering = true
            revision++
        }
        try {
            acquirePermit(checkCancelled)
            return releaseHandle(recovery = true)
        } catch (failure: Throwable) {
            recovering = false
            throw failure
        }
    }

    private fun acquirePermit(checkCancelled: () -> Unit) {
        do {
            checkCancelled()
        } while (!permit.tryAcquire(25, TimeUnit.MILLISECONDS))
    }

    fun tryAcquire(): Closeable? {
        val expected = revision
        if (recovering || !permit.tryAcquire(0, TimeUnit.MILLISECONDS)) return null
        return ordinaryHandle(expected)
    }

    private fun ordinaryHandle(expected: Long): Closeable? {
        if (!recovering && revision == expected) return releaseHandle()
        permit.release()
        return null
    }

    private fun releaseHandle(recovery: Boolean = false): Closeable {
        val released = AtomicBoolean()
        return Closeable {
            if (released.compareAndSet(false, true)) {
                if (recovery) recovering = false
                permit.release()
            }
        }
    }

    companion object {
        const val RECOVERY_REJECTION = "游戏异常恢复期间拒绝普通请求"
        val shared = GameRequestGate()
    }
}
