package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.service.GameResponseMonitor
import club.xiaojiawei.hs.app.service.GameTimeoutService
import club.xiaojiawei.hs.vision.capture.CaptureGate
import java.util.concurrent.TimeUnit

/**
 * 将游戏窗口响应状态接入共享采集
 * @author 肖嘉威
 * @date 2026/11/19 21:17
 */
internal object GameCaptureGate : CaptureGate {
    private const val MAX_PROBE_AGE_MS = 1500L

    private fun GameResponseMonitor.Snapshot.probeAge() = checkedAt?.let { System.nanoTime() - it }

    private fun isRecent(age: Long?) = age != null && age <= TimeUnit.MILLISECONDS.toNanos(MAX_PROBE_AGE_MS)

    override fun current(): CaptureGate.Permit {
        val state = GameTimeoutService.response()
        val allowed = state.canCapture && isRecent(state.probeAge())
        return CaptureGate.Permit(state.generation, state.windowGeneration, allowed, state.resumeAt)
    }

    fun checkMulliganResponse(expectedGeneration: Long) {
        val state = GameTimeoutService.response()
        val age = state.probeAge()
        val recent = isRecent(age)
        val allowed = state.canCapture && recent
        if (state.canInput && allowed && state.generation == expectedGeneration) return

        val reasons = buildList {
            if (!state.canInput) add("窗口状态不允许输入")
            if (!state.canCapture) add("窗口状态不允许采集")
            if (age == null) add("无探测记录")
            else if (!recent) add("探测结果超过${MAX_PROBE_AGE_MS}ms")
            if (state.generation != expectedGeneration) add("响应代次变化")
        }
        throw GameResponseUnavailable(
            "换牌期间游戏响应状态已改变，原因=${reasons.joinToString("、")}，state=${state.state}，error=${state.error}，" +
                    "generation=$expectedGeneration->${state.generation}，windowGeneration=${state.windowGeneration}，" +
                    "probeAgeMs=${age?.let { TimeUnit.NANOSECONDS.toMillis(it) }}，gate.allowed=$allowed"
        )
    }

    override fun requestProbe() = GameTimeoutService.requestProbe()
    override fun frameReady(generation: Long) = GameTimeoutService.frameReady(generation)
}
