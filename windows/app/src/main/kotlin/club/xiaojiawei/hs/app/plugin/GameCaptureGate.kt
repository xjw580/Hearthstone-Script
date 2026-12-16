package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.service.GameTimeoutService
import club.xiaojiawei.hs.vision.capture.CaptureGate
import java.util.concurrent.TimeUnit

/**
 * 将游戏窗口响应状态接入共享采集
 * @author 肖嘉威
 * @date 2026/11/19 21:17
 */
internal object GameCaptureGate : CaptureGate {
    override fun current(): CaptureGate.Permit {
        val state = GameTimeoutService.response()
        val recent = state.checkedAt?.let { System.nanoTime() - it <= TimeUnit.MILLISECONDS.toNanos(1500) } == true
        return CaptureGate.Permit(state.generation, state.windowGeneration, state.canCapture && recent, state.resumeAt)
    }

    override fun requestProbe() = GameTimeoutService.requestProbe()
    override fun frameReady(generation: Long) = GameTimeoutService.frameReady(generation)
}
