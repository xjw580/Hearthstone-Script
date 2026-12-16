package club.xiaojiawei.hs.vision.capture

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.IOException
import java.time.Clock

/**
 * 持有 Windows 窗口采集的客户区画面
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
class WgcFrameSource internal constructor(
    hwnd: Pointer,
    hdrToSdr: Boolean,
    private val api: WgcCaptureDll,
    private val clock: Clock = Clock.systemUTC(),
    private val systemRelativeTime100ns: () -> Long = ::performanceTime100ns,
    referenceWhiteNits: () -> Float = { DisplayWhiteLevel.read(hwnd) },
) : FrameSource {
    constructor(hwnd: Long, hdrToSdr: Boolean = true) : this(
        Pointer(hwnd), hdrToSdr, WgcCaptureDll.instance,
    )

    private var handle: Pointer? =
        api.wgcCreate(hwnd, if (hdrToSdr) 1 else 0, if (hdrToSdr) referenceWhiteNits() else 80f)
            ?: throw IOException("无法开启窗口采集：${api.wgcLastError()?.getWideString(0).orEmpty()}")
    private val nativeFrame = WgcNativeFrame()

    @Synchronized
    override fun read(): CapturedFrame? {
        val active = handle ?: throw IOException("窗口采集会话已关闭")
        val owner = PointerByReference()
        when (val result = api.wgcTryAcquire(active, nativeFrame, owner)) {
            0 -> return null
            1 -> Unit
            else -> throw IOException("窗口采集失败（$result）：${api.wgcLastError()?.getWideString(0).orEmpty()}")
        }
        val token = owner.value ?: throw IOException("窗口采集未返回帧句柄")
        var pixels: FramePixels? = null
        try {
            val frame = nativeFrame
            val data = frame.data
            if (data == null || frame.format != 0 || frame.width <= 0 || frame.height <= 0 ||
                (frame.height - 1L) * frame.rowPitch + frame.width.toLong() * 4 > Int.MAX_VALUE || frame.width.toLong() * 4 > frame.rowPitch
            ) throw IOException("窗口采集返回无效的 BGRA 帧")
            val receivedAt = clock.instant()
            val age100ns = systemRelativeTime100ns() - frame.systemRelativeTime100ns
            val capturedAt = receivedAt.minusNanos(Math.multiplyExact(age100ns.coerceAtLeast(0), 100L))
            val size = (frame.height - 1L) * frame.rowPitch + frame.width.toLong() * 4
            pixels = FramePixels.owned(frame.width, frame.height, frame.rowPitch, data.getByteBuffer(0, size)) {
                api.wgcReleaseFrame(token)
            }
            return CapturedFrame(frame.sequence, pixels, frame.systemRelativeTime100ns, capturedAt)
        } catch (failure: Throwable) {
            if (pixels == null) api.wgcReleaseFrame(token) else pixels.close()
            throw failure
        }
    }

    @Synchronized
    override fun close() {
        val active = handle ?: return
        handle = null
        api.wgcClose(active)
    }
}

private interface PerformanceCounter : StdCallLibrary {
    fun QueryPerformanceCounter(value: LongByReference): Boolean
    fun QueryPerformanceFrequency(value: LongByReference): Boolean
}

private val performanceCounter: PerformanceCounter by lazy {
    Native.load("kernel32", PerformanceCounter::class.java)
}

private val performanceFrequency: Long by lazy {
    val value = LongByReference()
    if (!performanceCounter.QueryPerformanceFrequency(value) || value.value <= 0) {
        throw IOException("无法读取系统性能计时频率")
    }
    value.value
}

private fun performanceTime100ns(): Long {
    val value = LongByReference()
    val frequency = performanceFrequency
    if (!performanceCounter.QueryPerformanceCounter(value)) throw IOException("无法读取系统性能计时")
    return value.value / frequency * 10_000_000L + value.value % frequency * 10_000_000L / frequency
}

