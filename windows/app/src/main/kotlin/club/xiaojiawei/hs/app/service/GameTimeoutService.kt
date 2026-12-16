package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser.SMTO_ABORTIFHUNG
import com.sun.jna.platform.win32.WinUser.SMTO_BLOCK
import com.sun.jna.ptr.IntByReference
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * @author 肖嘉威
 * @date 2025/3/24 17:21
 */
object GameTimeoutService : Service<Int>() {
    private val monitor = GameResponseMonitor()
    private val wakeup = Semaphore(0)

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var demandUntil = 0L

    override val isRunning: Boolean get() = thread?.isAlive == true

    internal fun response(): GameResponseMonitor.Snapshot {
        demandUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        start()
        return monitor.snapshot
    }

    internal fun requestProbe() {
        val state = response()
        if (state.checkedAt?.let { System.nanoTime() - it < TimeUnit.MILLISECONDS.toNanos(250) } == true) return
        if (wakeup.availablePermits() == 0) wakeup.release()
    }

    internal fun frameReady(generation: Long) = monitor.frameReady(generation)

    private fun window(): GameResponseMonitor.Window? {
        val hwnd = ScriptStatus.gameHWND?.takeIf { User32.INSTANCE.IsWindow(it) }
            ?: GameUtil.findGameHWND() ?: return null
        val pid = IntByReference()
        if (User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid) == 0) return null
        val process = ProcessHandle.of(pid.value.toLong()).orElse(null) ?: return null
        return GameResponseMonitor.Window(
            Pointer.nativeValue(hwnd.pointer),
            pid.value,
            process.info().startInstant().orElse(null)
        )
    }

    private fun probe(expected: GameResponseMonitor.Snapshot, restartMillis: Long): GameResponseMonitor.Snapshot {
        val hwnd = WinDef.HWND(Pointer(checkNotNull(expected.window).handle))
        Native.setLastError(0)
        val result = User32.INSTANCE.SendMessageTimeout(
            hwnd, User32ExDll.WM_NULL, WinDef.WPARAM(), WinDef.LPARAM(),
            SMTO_ABORTIFHUNG or SMTO_BLOCK, 300, null,
        )
        val error = Native.getLastError()
        val currentWindow = window()
        if (thread !== Thread.currentThread()) return monitor.snapshot
        if (currentWindow != expected.window) return monitor.select(currentWindow)
        val outcome = when {
            result.toLong() != 0L -> GameResponseMonitor.ProbeEnum.RESPONSIVE
            error == 1460 -> GameResponseMonitor.ProbeEnum.TIMEOUT
            else -> GameResponseMonitor.ProbeEnum.FAILED
        }
        return monitor.record(expected, outcome, restartMillis, error.takeIf { result.toLong() == 0L })
    }

    override fun execStart(): Boolean {
        val worker = Thread({
            var restartGeneration: Long? = null
            var waitingSince: Long? = null
            var waitingLogged = false
            try {
                while (thread === Thread.currentThread() && !Thread.currentThread().isInterrupted) {
                    val restartMillis = ConfigUtil.getInt(ConfigEnum.GAME_TIMEOUT).coerceAtLeast(0).toLong() * 1000
                    val active = WorkRuleListener.working && restartMillis > 0 || System.nanoTime() < demandUntil
                    if (active) {
                        val expected = monitor.select(window())
                        if (expected.window != null) {
                            val state = probe(expected, if (WorkRuleListener.working) restartMillis else 0)
                            if (thread !== Thread.currentThread()) break
                            if (state.state == GameResponseMonitor.StateEnum.WAITING) {
                                val began = waitingSince ?: System.nanoTime().also { waitingSince = it }
                                if (!waitingLogged && System.nanoTime() - began >= TimeUnit.SECONDS.toNanos(2)) {
                                    log.info { "等待游戏窗口响应：系统错误码=${state.error}" }
                                    waitingLogged = true
                                }
                            } else if (state.canCapture) {
                                if (waitingLogged) log.info { "游戏窗口已恢复响应" }
                                waitingSince = null
                                waitingLogged = false
                            }
                            if (state.state == GameResponseMonitor.StateEnum.TIMED_OUT && restartGeneration != state.generation) {
                                restartGeneration = state.generation
                                log.warn { "游戏持续无响应超过${restartMillis / 1000}秒，准备重启" }
                                Core.restart()
                            }
                        }
                    } else monitor.select(null)
                    wakeup.tryAcquire(500, TimeUnit.MILLISECONDS)
                    wakeup.drainPermits()
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (failure: Exception) {
                log.error(failure) { "游戏响应检测失败" }
            } finally {
                synchronized(this) {
                    if (thread === Thread.currentThread()) {
                        monitor.invalidate()
                        thread = null
                    }
                }
            }
        }, "GameTimeout Thread").apply { isDaemon = true }
        thread = worker
        worker.start()
        return true
    }

    override fun execStop(): Boolean {
        thread?.interrupt()
        thread = null
        monitor.invalidate()
        return true
    }

    override fun getStatus(value: Int?): Boolean = (value ?: ConfigUtil.getInt(ConfigEnum.GAME_TIMEOUT)) > 0
}
