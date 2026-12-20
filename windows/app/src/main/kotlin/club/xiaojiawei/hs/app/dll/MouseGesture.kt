package club.xiaojiawei.hs.app.dll

import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.input.GesturePlan
import club.xiaojiawei.hs.common.input.GesturePlanner
import club.xiaojiawei.hs.common.input.InputDeviceEnum
import club.xiaojiawei.hs.common.input.InputProfile
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.ptr.IntByReference
import java.io.IOException
import kotlin.math.roundToInt

/**
 * 将客户区内的鼠标手势一次提交给原生执行器。
 * @author 肖嘉威
 * @date 2026/12/20 20:28
 */
internal class MouseGesture(
    private val window: HWND,
    private val mode: Int,
    speed: Int,
    private val width: Int,
    private val height: Int,
    private val checkAllowed: () -> Unit,
) {
    private val planner = GesturePlanner(InputProfile(InputDeviceEnum.MOUSE, speed))

    fun move(
        from: PixelPoint, to: ProjectedInput, via: List<PixelPoint> = emptyList(), constrained: Boolean = false,
    ) {
        val start = PixelPoint(from.x.coerceIn(0, width - 1), from.y.coerceIn(0, height - 1))
        execute(planner.hover(start, to, width, height, via, constrained))
    }

    fun beforeClick() = Thread.sleep(planner.timing.beforeClickMillis().toLong())

    fun click(point: PixelPoint, right: Boolean = false) = execute(planner.click(point), right)

    fun drag(from: PixelPoint, to: ProjectedInput) = execute(planner.drag(from, to, width, height))

    private fun execute(plan: GesturePlan, right: Boolean = false) {
        plan.requireInside(width, height)
        val words = IntArray(plan.samples.size * 5)
        plan.samples.forEachIndexed { i, sample ->
            val offset = i * 5
            words[offset] = sample.x.roundToInt()
            words[offset + 1] = sample.y.roundToInt()
            words[offset + 2] = sample.phase.code
            words[offset + 3] = sample.offsetMicros
            words[offset + 4] = if (sample.required) 1 else 0
        }
        var interrupted: Throwable? = null
        val releaseError = IntByReference()
        val rect = RECT()
        val error = CSystemDll.INSTANCE.executeMouseGesture(
            window, mode, if (right) 1 else 0, words, words.size,
            {
                try {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("鼠标输入已中断")
                    checkAllowed()
                    check(
                        User32.INSTANCE.GetClientRect(
                            window,
                            rect
                        ) && rect.width() == width && rect.height() == height
                    ) {
                        "鼠标输入期间窗口大小发生变化"
                    }
                    1
                } catch (cause: Throwable) {
                    interrupted = cause
                    0
                }
            },
            releaseError,
        )
        val failure = interrupted ?: if (error != 0) IOException("鼠标输入失败，系统错误码=$error") else null
        if (releaseError.value != 0) {
            val releaseFailure = IOException("鼠标释放失败，系统错误码=${releaseError.value}")
            if (failure == null) throw releaseFailure
            failure.addSuppressed(releaseFailure)
        }
        if (failure != null) throw failure
    }
}
