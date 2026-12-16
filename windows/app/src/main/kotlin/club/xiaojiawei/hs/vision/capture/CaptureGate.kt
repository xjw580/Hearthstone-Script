package club.xiaojiawei.hs.vision.capture

import java.time.Instant

/**
 * 采集许可与恢复帧边界
 * @author 肖嘉威
 * @date 2026/11/19 21:17
 */
interface CaptureGate {
    data class Permit(
        val generation: Long = 0,
        val sourceGeneration: Long = 0,
        val allowed: Boolean = true,
        val notBefore: Instant? = null,
    )

    fun current(): Permit
    fun requestProbe() {}
    fun frameReady(generation: Long) {}

    companion object {
        val OPEN: CaptureGate = object : CaptureGate {
            override fun current() = Permit()
        }
    }
}
