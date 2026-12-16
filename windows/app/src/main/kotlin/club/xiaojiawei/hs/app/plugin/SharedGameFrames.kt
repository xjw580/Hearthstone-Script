package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.GameCaptureModeEnum
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.service.GameTimeoutService
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.vision.capture.CaptureGate
import club.xiaojiawei.hs.vision.capture.FramePixels
import club.xiaojiawei.hs.vision.capture.SharedFrames
import club.xiaojiawei.hs.vision.capture.WgcFrameSource
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.HWND
import java.io.IOException
import java.time.Clock

/**
 * 按需求共享游戏新帧，只保留最新画面
 * @author 肖嘉威
 * @date 2026/10/28 21:35
 */
class SharedGameFrames internal constructor(
    openSource: () -> FrameSource,
    nanoTime: () -> Long = System::nanoTime,
    clock: Clock = Clock.systemUTC(),
    gate: CaptureGate = CaptureGate.OPEN,
) {
    private val frames = SharedFrames(openSource, nanoTime, clock, gate) { failure ->
        log.warn(failure) { "关闭游戏画面采集失败" }
    }

    fun acquire(intervalMillis: Long) = frames.acquire(intervalMillis)

    companion object {
        val shared: SharedGameFrames by lazy {
            SharedGameFrames(openSource = {
                openFrameSource(GameCaptureModeEnum.fromConfig(ConfigEnum.GAME_CAPTURE_MODE.getString()))
            }, gate = GameCaptureGate)
        }
    }
}

typealias SharedFrame = club.xiaojiawei.hs.vision.capture.SharedFrame
internal typealias CapturedFrame = club.xiaojiawei.hs.vision.capture.CapturedFrame
internal typealias FrameSource = club.xiaojiawei.hs.vision.capture.FrameSource

internal fun openFrameSource(
    mode: GameCaptureModeEnum,
    openWgc: () -> FrameSource = {
        val window = GameTimeoutService.response().window ?: throw IOException("未找到游戏窗口")
        val hwnd = HWND(Pointer(window.handle))
        WgcGameFrameSource(
            prepare = { prepareWindow(hwnd) },
            open = {
                WgcFrameSource(
                    window.handle,
                    ConfigEnum.WGC_HDR_TO_SDR.getBoolean()
                )
            },
        )
    },
    openInjected: () -> FrameSource = { NativeFrameSource() },
    willInject: () -> Boolean = {
        ConfigEnum.ALLOW_GAME_INJECT.getBoolean() && InjectionManager.gameRequirements().isNotEmpty()
    },
): FrameSource = when (mode) {
    GameCaptureModeEnum.AUTO -> if (willInject()) openInjected() else openWgc()
    GameCaptureModeEnum.WGC -> openWgc()
    GameCaptureModeEnum.HOOK -> openInjected()
}

/**
 * 在开启及读取 WGC 画面前恢复游戏窗口
 * @author 肖嘉威
 * @date 2026/11/12 17:26
 */
internal class WgcGameFrameSource(
    private val prepare: () -> Unit,
    open: () -> FrameSource,
) : FrameSource {
    private val source: FrameSource

    init {
        prepare()
        source = open()
    }

    override fun read(): CapturedFrame? {
        prepare()
        return source.read()
    }

    override fun close() = source.close()
}

/**
 * 读取共享内存采集画面并复制独立像素
 * @author 肖嘉威
 * @date 2026/10/28 21:35
 */
private class NativeFrameSource : FrameSource {
    private val capture = GameCapture.acquire()
    private val reader = FrameReader()
    private var previousSequence: Int? = null

    init {
        if (!reader.initialize()) {
            capture.close()
            throw IOException("无法初始化游戏画面读取器")
        }
    }

    override fun read(): CapturedFrame? {
        val frame = reader.tryReadFrame() ?: return null
        if (previousSequence == null) {
            previousSequence = frame.frameCounter
            return null
        }
        if (frame.frameCounter == previousSequence) return null
        if (frame.format != 0 && frame.format != 1) throw IOException("不支持的画面格式：${frame.format}")
        val image =
            FramePixels.copyOf(frame.width, frame.height, frame.width * 4, frame.buffer.duplicate().apply { rewind() })
        previousSequence = frame.frameCounter
        return CapturedFrame(frame.frameCounter.toLong(), image)
    }

    override fun close() {
        try {
            reader.close()
        } finally {
            capture.close()
        }
    }
}
