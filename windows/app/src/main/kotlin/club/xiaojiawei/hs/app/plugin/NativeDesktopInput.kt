package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.automation.GamePresentationTiming

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.app.config.DRIVER_LOCK
import club.xiaojiawei.hs.app.dll.moveMouseChecked
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.service.DisplayGameRectPosService
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.prepareMouseWindow
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import com.sun.jna.ptr.IntByReference
import com.sun.jna.Pointer
import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CancellationException

/**
 * 仅在自动化运行且用户已明确选择新 SDK 策略时，才允许到达原生输入端口。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class NativeDesktopInput internal constructor(
    private val sendClick: (ClientGeometry, Pixel) -> Unit,
    private val sendDrag: (ClientGeometry, Pixel, Pixel, Int, CSystemDll.DragContinuation, IntByReference) -> Int =
        { geometry, from, to, speed, canContinue, releaseError ->
            CSystemDll.INSTANCE.simulateHumanDragMouse(
                from.x, from.y, to.x, to.y, WinDef.HWND(Pointer(geometry.handle)),
                speed, geometry.inputMode, canContinue, releaseError
            )
        },
    private val mouseSpeed: () -> Int = { ConfigUtil.getInt(ConfigEnum.PAUSE_STEP) },
    private val prepareInput: (ClientGeometry) -> Unit = { expected ->
        GameInputReadiness.shared.requireReady(expected.handle)
        if (ConfigExUtil.getMouseControlMode().code != expected.inputMode)
            throw ConfirmationRejected("鼠标模式已改变，未发送输入")
        val current = readGeometry(WinDef.HWND(Pointer(expected.handle)), expected.inputMode)
        if (!WorkRuleListener.working || !ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE))
            throw CancellationException("鼠标输入已暂停")
        if (current != expected) throw ConfirmationRejected("游戏窗口位置或大小已改变，未发送输入")
    },
    private val sendMove: (ClientGeometry, Pixel, Pixel, Int) -> Unit = { geometry, from, to, speed ->
        moveMouseChecked(from.x, from.y, to.x, to.y, WinDef.HWND(Pointer(geometry.handle)), speed, geometry.inputMode)
    },
) : DesktopInput {
    constructor() : this(
        { geometry, pixel ->
            CSystemDll.INSTANCE.leftClick(
                pixel.x.toLong(),
                pixel.y.toLong(),
                WinDef.HWND(Pointer(geometry.handle)),
                geometry.inputMode
            )
        },
    )

    private var previous: Pair<ClientGeometry, Pixel>? = null

    override val responseAvailable: Boolean get() = GameInputReadiness.shared.isReady
    override val responseGeneration: Long get() = GameInputReadiness.shared.generation
    override fun checkMulliganResponse(expectedGeneration: Long) =
        GameCaptureGate.checkMulliganResponse(expectedGeneration)

    override fun pollResponse(): Boolean = GameInputReadiness.shared.poll()
    override fun awaitResponse(checkAllowed: () -> Unit) = GameInputReadiness.shared.await(checkAllowed)
    override fun closeResponseCheck() = GameInputReadiness.shared.close()

    override fun presentationDelay(snapshot: GameSnapshot): Duration =
        GamePresentationTiming.presentationDelay(snapshot)

    override fun geometry(): ClientGeometry? {
        if (!WorkRuleListener.working || !ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE)) return null
        val window = ScriptStatus.gameHWND ?: return null
        GameInputReadiness.shared.requireReady(Pointer.nativeValue(window.pointer))
        val geometry = readGeometry(window, ConfigExUtil.getMouseControlMode().code)
        if (!WorkRuleListener.working || !ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE)) return null
        return geometry
    }

    override fun exclusive(action: () -> Unit) {
        DRIVER_LOCK.lockInterruptibly()
        try {
            action()
        } finally {
            DRIVER_LOCK.unlock()
        }
    }

    override fun click(geometry: ClientGeometry, target: ProjectedInput) {
        prepareInput(geometry)
        val pixel = target.pixel
        sendClick(geometry, pixel)
        previous = geometry to pixel
    }

    override fun rightClick(geometry: ClientGeometry, target: ProjectedInput) {
        rightClick(geometry, target.pixel)
    }

    private fun rightClick(geometry: ClientGeometry, pixel: Pixel) {
        prepareInput(geometry)
        CSystemDll.INSTANCE.rightClick(
            pixel.x.toLong(), pixel.y.toLong(),
            WinDef.HWND(Pointer(geometry.handle)), geometry.inputMode
        )
        previous = geometry to pixel
    }

    override fun move(geometry: ClientGeometry, target: ProjectedInput, dragTo: ProjectedInput?) {
        prepareInput(geometry)
        DisplayGameRectPosService.show(geometry.width, geometry.height, target.bounds)
        if (dragTo != null) DisplayGameRectPosService.show(geometry.width, geometry.height, dragTo.bounds)
        movePointer(geometry, target.pixel)
    }

    override fun move(geometry: ClientGeometry, pixel: Pixel) {
        prepareInput(geometry)
        movePointer(geometry, pixel)
    }

    private fun movePointer(geometry: ClientGeometry, pixel: Pixel) {
        val start = pointerPosition(geometry) { pixel }
        previous = null
        sendMove(geometry, start, pixel, mouseSpeed())
        previous = geometry to pixel
    }

    override fun beforeClick() {
        Thread.sleep(60)
    }

    override fun awaitEndTurnReady(policy: InputReadinessPolicyEnum, timeout: Duration, clearPointer: () -> Unit, checkAllowed: () -> Unit) {
        EndTurnReadiness().await(policy, timeout, clearPointer, checkAllowed)
    }

    override fun mulliganView(regions: List<PixelRect>): DesktopMulliganView = OpenCvMulliganView(regions)

    /** 按下、移动和释放全程使用本次动作选定的消息、事件或驱动后端。 */
    override fun drag(geometry: ClientGeometry, from: ProjectedInput, to: ProjectedInput, checkCancelled: () -> Unit) {
        previous = null
        checkDragResult({
            prepareInput(geometry)
            checkCancelled()
        }) { canContinue, releaseError ->
            sendDrag(geometry, from.pixel, to.pixel, mouseSpeed(), canContinue, releaseError)
        }
        previous = geometry to to.pixel
    }

    override fun betweenClicks(delayMillis: Long) {
        Thread.sleep(delayMillis)
    }

    override fun afterAbilitySelection(delay: Duration) {
        Thread.sleep(delay)
    }

    override val supportsSelectionCancellation: Boolean get() = true

    override fun cancelSelection(geometry: ClientGeometry) {
        val point = pointerPosition(geometry) { DesktopActionLayout.visualPointer(geometry) }
        rightClick(geometry, point)
    }

    private fun pointerPosition(geometry: ClientGeometry, initialMessagePosition: () -> Pixel): Pixel {
        previous?.let { (area, point) -> if (area == geometry) return point }
        if (geometry.inputMode == MouseControlModeEnum.MESSAGE.code) return initialMessagePosition()
        return clientCursor(WinDef.HWND(Pointer(geometry.handle)))
    }

    override fun recoverSelection(geometry: ClientGeometry, checkAllowed: () -> Unit) {
        checkAllowed()
        val point = DesktopActionLayout.visualPointer(geometry)
        move(geometry, point)
        checkAllowed()
        rightClick(geometry, point)
        val after = Instant.now()
        val deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos()
        SharedGameFrames.shared.acquire(33).use { reader ->
            while (true) {
                checkAllowed()
                GameInputReadiness.shared.requireReady(geometry.handle)
                val frame = reader.inputBoundary(after)
                reader.captureFailure?.let { throw it }
                if (frame != null && reader.isCurrent(frame)) return
                if (System.nanoTime() >= deadline) throw GameResponseUnavailable("取消选择后未取得新画面")
                Thread.sleep(25)
            }
        }
    }

    private interface ClientWindowApi : StdCallLibrary {
        fun ClientToScreen(window: WinDef.HWND, point: WinDef.POINT): Boolean
        fun ScreenToClient(window: WinDef.HWND, point: WinDef.POINT): Boolean
    }

    companion object {
        internal fun clientCursor(window: WinDef.HWND): Pixel {
            val cursor = WinDef.POINT()
            check(User32.INSTANCE.GetCursorPos(cursor) && windowApi.ScreenToClient(window, cursor)) {
                "无法读取当前鼠标位置"
            }
            return Pixel(cursor.x, cursor.y)
        }

        internal fun readGeometry(window: WinDef.HWND, mouseMode: Int): ClientGeometry {
            prepareMouseWindow(window, mouseMode)
            val rect = checkNotNull(ScriptStatus.readGameRect(window)) { "游戏窗口没有有效的客户区尺寸" }
            val origin = WinDef.POINT()
            check(mouseMode == MouseControlModeEnum.MESSAGE.code || windowApi.ClientToScreen(window, origin)) {
                "读取游戏窗口坐标失败"
            }
            return ClientGeometry(
                Pointer.nativeValue(window.pointer), rect.right - rect.left, rect.bottom - rect.top,
                origin.x, origin.y, mouseMode,
            )
        }

        private val windowApi: ClientWindowApi by lazy { Native.load("user32", ClientWindowApi::class.java) }
    }
}

internal fun checkDragResult(
    checkAllowed: () -> Unit,
    send: (CSystemDll.DragContinuation, IntByReference) -> Int,
) {
    var interrupted: Throwable? = null
    val releaseError = IntByReference()
    val error = send({
        try {
            checkAllowed()
            1
        } catch (cause: Throwable) {
            interrupted = cause
            0
        }
    }, releaseError)
    val failure = interrupted ?: if (error != 0) IOException("鼠标拖动失败，系统错误码=$error") else null
    if (releaseError.value != 0) {
        val releaseFailure = IOException("鼠标释放失败，系统错误码=${releaseError.value}")
        if (failure == null) throw releaseFailure
        failure.addSuppressed(releaseFailure)
    }
    if (failure != null) throw failure
}
