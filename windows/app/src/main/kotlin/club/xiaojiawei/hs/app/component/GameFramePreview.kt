package club.xiaojiawei.hs.app.component

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.plugin.AndroidProjectionPreview
import club.xiaojiawei.hs.app.plugin.DesktopPreviewInput
import club.xiaojiawei.hs.app.plugin.Pixel
import club.xiaojiawei.hs.app.plugin.SharedGameFrames
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.core.ProjectionPreview.ControlStatusEnum
import club.xiaojiawei.hs.vision.capture.FramePixels
import javafx.css.PseudoClass
import javafx.fxml.FXML
import javafx.fxml.FXMLLoader
import javafx.geometry.Dimension2D
import javafx.geometry.Point2D
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ToggleButton
import javafx.scene.control.Tooltip
import javafx.scene.image.ImageView
import javafx.scene.image.PixelFormat
import javafx.scene.image.WritableImage
import javafx.scene.input.KeyCode
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.BorderPane
import javafx.scene.layout.Pane
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

/**
 * 单路游戏画面预览
 * @author 肖嘉威
 * @date 2026/12/7 21:21
 */
class GameFramePreview(
    title: String,
    private val serial: String?,
    private val onSizeChanged: () -> Unit,
    private val onInputError: (String) -> Unit,
    remove: () -> Unit,
) : BorderPane(), AutoCloseable {
    @FXML
    protected lateinit var titleLabel: Label

    @FXML
    protected lateinit var statusLabel: Label

    @FXML
    protected lateinit var removeButton: Button

    @FXML
    protected lateinit var manualButton: ToggleButton

    @FXML
    protected lateinit var frameView: ImageView

    @FXML
    protected lateinit var waitingLabel: Label

    @FXML
    protected lateinit var resizeHandle: Pane

    private sealed interface Update {
        data class Desktop(val pixels: FramePixels, val target: DesktopPreviewInput.Target?) : Update
        data class Android(val preview: AndroidProjectionPreview, val frame: AndroidProjectionPreview.Frame) : Update
        data class Waiting(val message: String) : Update
    }

    private sealed class InputTarget(val width: Int, val height: Int) {
        data class Desktop(val window: DesktopPreviewInput.Target) : InputTarget(window.width, window.height)
        data class Android(
            val preview: AndroidProjectionPreview,
            val token: Long,
            val imageWidth: Int,
            val imageHeight: Int
        ) :
            InputTarget(imageWidth, imageHeight)
    }

    private class ManualInput(val target: InputTarget)
    private data class Press(val input: ManualInput, val button: MouseButton, val point: Pixel)

    private val lock = Any()
    private var pending: Update? = null
    private var connection: AndroidProjectionPreview? = null

    @Volatile
    private var closed = false
    private var hasDisplayedFrame = false
    private var requestedSize: Dimension2D? = null
    private var inputTarget: InputTarget? = null
    private var androidControlStatus = ControlStatusEnum.NO_FRAME
    private val inputWorker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("game-frame-input").factory())

    @Volatile
    private var manualInput: ManualInput? = null
    private var press: Press? = null

    init {
        FXMLLoader(javaClass.getResource("/fxml/component/GameFramePreview.fxml")).apply {
            setRoot(this@GameFramePreview)
            setController(this@GameFramePreview)
            load<Any>()
        }
        titleLabel.text = title
        removeButton.accessibleText = "移除 $title 画面"
        removeButton.tooltip = Tooltip("移除画面")
        removeButton.setOnAction { remove() }
        waitingLabel.text = if (serial == null) "等待 Windows 端游戏启动" else "等待安卓端开启屏幕投影"
        initializeResizeHandle()
        initializeManualControl()
    }

    private fun initializeManualControl() {
        val hint = Tooltip()
        statusLabel.tooltip = hint
        manualButton.tooltip = hint
        refreshManualControl()
        manualButton.setOnAction {
            if (manualButton.isSelected && manualControlUnavailable() == null) {
                manualInput = ManualInput(checkNotNull(inputTarget))
            } else stopManualControl()
            refreshManualControl()
        }
        frameView.setOnMousePressed { event ->
            val input = manualInput ?: return@setOnMousePressed
            val accepted = event.button == MouseButton.PRIMARY ||
                    (event.button == MouseButton.SECONDARY && input.target is InputTarget.Desktop)
            if (press != null || !accepted) {
                return@setOnMousePressed
            }
            val point = imagePoint(event, input.target) ?: return@setOnMousePressed
            press = Press(input, event.button, point)
            event.consume()
        }
        frameView.setOnMouseDragged { event -> if (press != null) event.consume() }
        frameView.setOnMouseReleased { event ->
            val current = press ?: return@setOnMouseReleased
            if (current.button != event.button) return@setOnMouseReleased
            press = null
            event.consume()
            val point = imagePoint(event, current.input.target) ?: return@setOnMouseReleased
            val right = current.button == MouseButton.SECONDARY
            val click = event.isStillSincePress
            if (!click && (right || current.point == point)) return@setOnMouseReleased
            sendManualInput(current.input, if (click) point else current.point, point, right)
        }
    }

    private fun imagePoint(event: MouseEvent, target: InputTarget): Pixel? {
        val point = frameView.sceneToLocal(event.sceneX, event.sceneY)
        val bounds = frameView.boundsInLocal
        if (bounds.width <= 0 || bounds.height <= 0) return null
        val x = (point.x - bounds.minX) / bounds.width
        val y = (point.y - bounds.minY) / bounds.height
        if (x !in 0.0..<1.0 || y !in 0.0..<1.0) return null
        return Pixel((x * target.width).toInt(), (y * target.height).toInt())
    }

    private fun sendManualInput(input: ManualInput, from: Pixel, to: Pixel, right: Boolean) {
        inputWorker.execute {
            try {
                when (val target = input.target) {
                    is InputTarget.Desktop -> DesktopPreviewInput(target.window).send(
                        from,
                        to,
                        right
                    ) { manualInput === input }

                    is InputTarget.Android -> target.preview.touch(target.token, from, to) { manualInput === input }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: CancellationException) {
                return@execute
            } catch (failure: Exception) {
                runUI {
                    if (manualInput === input) {
                        stopManualControl()
                        onInputError(failure.message ?: "发送鼠标操作失败")
                    }
                }
            }
        }
    }

    private fun manualControlUnavailable(): String? {
        if (serial == null) return when {
            !DesktopPreviewInput.isMessageMode() -> "手动控制仅在消息模式（MESSAGE）下可用"
            !ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE) -> "请在开发设置中启用鼠标"
            inputTarget == null -> "等待 Windows 游戏画面"
            else -> null
        }
        return when (androidControlStatus) {
            ControlStatusEnum.NO_FRAME -> "等待安卓游戏画面"
            ControlStatusEnum.SHIZUKU_UNAVAILABLE -> "请在安卓端连接并授权 Shizuku"
            ControlStatusEnum.UNSUPPORTED_GEOMETRY -> "请在安卓端投影整个屏幕"
            ControlStatusEnum.READY -> null
        }
    }

    private fun refreshManualControl() {
        val unavailable = manualControlUnavailable()
        val input = manualInput
        if (input != null && (unavailable != null || input.target != inputTarget)) stopManualControl()
        val hint = unavailable ?: if (serial == null) "在画面内点击，或按住左键拖动后松开"
        else "左键点击对应点按，按住左键拖动后松开对应滑动"
        manualButton.isDisable = unavailable != null
        manualButton.accessibleHelp = hint
        manualButton.tooltip.text = hint
    }

    private fun stopManualControl() {
        manualInput = null
        press = null
        manualButton.isSelected = false
    }

    fun enableReordering(beginDrag: () -> Unit, move: (Int) -> Unit) {
        titleLabel.isFocusTraversable = true
        titleLabel.accessibleHelp = "拖动标题排序，左右方向键移动画面"
        titleLabel.tooltip = Tooltip(
            if (serial == null) "拖动标题排序" else "ADB 序列号：$serial\n拖动标题排序",
        )
        var primaryPressed = false
        titleLabel.setOnMousePressed { primaryPressed = it.button == MouseButton.PRIMARY }
        titleLabel.setOnMouseReleased { primaryPressed = false }
        titleLabel.setOnDragDetected { event ->
            if (primaryPressed) {
                beginDrag()
                event.consume()
            }
        }
        titleLabel.setOnKeyPressed { event ->
            val offset = when (event.code) {
                KeyCode.LEFT -> -1
                KeyCode.RIGHT -> 1
                else -> return@setOnKeyPressed
            }
            move(offset)
            titleLabel.requestFocus()
            event.consume()
        }
    }

    fun showInsertion(after: Boolean?) {
        pseudoClassStateChanged(DROP_BEFORE, after == false)
        pseudoClassStateChanged(DROP_AFTER, after == true)
    }

    internal val isAutoSized: Boolean
        get() = requestedSize == null

    internal fun layoutSize(defaultWidth: Double, defaultHeight: Double, availableWidth: Double): Dimension2D {
        val size = requestedSize
        return Dimension2D(
            (size?.width ?: defaultWidth).coerceAtMost(availableWidth),
            (size?.height ?: defaultHeight).coerceAtLeast(MIN_HEIGHT),
        )
    }

    private fun initializeResizeHandle() {
        Tooltip.install(resizeHandle, Tooltip("拖动调整大小，双击恢复自动尺寸"))
        var start = Point2D.ZERO
        var initialSize = Dimension2D(0.0, 0.0)
        resizeHandle.setOnMousePressed { event ->
            if (event.button == MouseButton.PRIMARY) {
                resizeHandle.requestFocus()
                start = Point2D(event.screenX, event.screenY)
                initialSize = Dimension2D(width, height)
                event.consume()
            }
        }
        resizeHandle.setOnMouseDragged { event ->
            if (event.isPrimaryButtonDown) {
                resizePreview(initialSize.width + event.screenX - start.x, initialSize.height + event.screenY - start.y)
                event.consume()
            }
        }
        resizeHandle.setOnMouseClicked { event ->
            if (event.button == MouseButton.PRIMARY && event.clickCount == 2) {
                resetSize()
                event.consume()
            }
        }
        resizeHandle.setOnKeyPressed { event ->
            when (event.code) {
                KeyCode.LEFT -> resizePreview(width - KEY_RESIZE_STEP, height)
                KeyCode.RIGHT -> resizePreview(width + KEY_RESIZE_STEP, height)
                KeyCode.UP -> resizePreview(width, height - KEY_RESIZE_STEP)
                KeyCode.DOWN -> resizePreview(width, height + KEY_RESIZE_STEP)
                KeyCode.HOME -> resetSize()
                else -> return@setOnKeyPressed
            }
            event.consume()
        }
    }

    private fun resizePreview(width: Double, height: Double) {
        requestedSize = Dimension2D(width.coerceAtLeast(MIN_WIDTH), height.coerceAtLeast(MIN_HEIGHT))
        onSizeChanged()
    }

    private fun resetSize() {
        requestedSize = null
        onSizeChanged()
    }

    fun start() {
        go {
            while (!closed) {
                try {
                    if (serial == null) receiveDesktop() else receiveAndroid(serial)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@go
                } catch (failure: Exception) {
                    val message = if (serial == null) {
                        failure.localizedMessage ?: "无法读取 Windows 画面"
                    } else {
                        "等待安卓设备连接并开启屏幕投影"
                    }
                    publish(Update.Waiting(message))
                }
                if (!closed) Thread.sleep(1000)
            }
        }
    }

    private fun receiveDesktop() {
        if (!GameUtil.isAliveOfGame()) {
            publish(Update.Waiting("等待 Windows 端游戏启动"))
            return
        }
        SharedGameFrames.shared.acquire(16).use { capture ->
            var lastId: Long? = null
            while (!closed) {
                val frame = capture.latest()
                if (frame == null) {
                    publish(Update.Waiting(capture.captureFailure?.message ?: "等待游戏画面"))
                    if (!GameUtil.isAliveOfGame()) return
                } else if (frame.id != lastId) {
                    publish(Update.Desktop(frame.image.retain(), DesktopPreviewInput.target(frame)))
                }
                lastId = frame?.id
                Thread.sleep(16)
            }
        }
    }

    private fun receiveAndroid(serial: String) {
        AndroidProjectionPreview(serial).use { preview ->
            synchronized(lock) {
                if (closed) return
                connection = preview
            }
            try {
                preview.receive({ !closed }) { frame ->
                    publish(if (frame == null) Update.Waiting("等待投影画面") else Update.Android(preview, frame))
                }
            } finally {
                synchronized(lock) { connection = null }
            }
        }
    }

    private fun publish(update: Update) = synchronized(lock) {
        if (closed) {
            (update as? Update.Desktop)?.pixels?.close()
        } else {
            (pending as? Update.Desktop)?.pixels?.close()
            pending = update
        }
    }

    fun render() {
        val update = synchronized(lock) { pending.also { pending = null } }
        when (update) {
            is Update.Desktop -> update.pixels.use { pixels ->
                inputTarget = update.target?.let { InputTarget.Desktop(it) }
                val image = (frameView.image as? WritableImage)?.takeIf {
                    it.width.toInt() == pixels.width && it.height.toInt() == pixels.height
                } ?: WritableImage(pixels.width, pixels.height)
                image.pixelWriter.setPixels(
                    0, 0, pixels.width, pixels.height,
                    PixelFormat.getByteBgraInstance(), pixels.buffer(), pixels.rowPitch
                )
                frameView.image = image
            }

            is Update.Android -> {
                val frame = update.frame
                frameView.image = frame.image
                androidControlStatus = frame.controlStatus
                inputTarget = frame.controlToken?.let {
                    InputTarget.Android(update.preview, it, frame.image.width.toInt(), frame.image.height.toInt())
                }
            }

            is Update.Waiting -> {
                inputTarget = null
                androidControlStatus = ControlStatusEnum.NO_FRAME
                frameView.image = null
            }

            null -> Unit
        }
        refreshManualControl()
        if (update == null) return
        val waiting = update as? Update.Waiting
        if (waiting == null) hasDisplayedFrame = true
        statusLabel.text = when {
            waiting == null -> "已连接"
            hasDisplayedFrame -> "正在重连"
            else -> "等待连接"
        }
        statusLabel.pseudoClassStateChanged(CONNECTED, waiting == null)
        waitingLabel.text = waiting?.message.orEmpty()
    }

    override fun close() {
        val preview = synchronized(lock) {
            if (closed) return
            closed = true
            (pending as? Update.Desktop)?.pixels?.close()
            pending = null
            connection
        }
        stopManualControl()
        inputWorker.shutdownNow()
        runCatching { preview?.close() }
        frameView.image = null
    }

    private companion object {
        const val MIN_WIDTH = 180.0
        const val MIN_HEIGHT = 120.0
        const val KEY_RESIZE_STEP = 16.0
        val CONNECTED: PseudoClass = PseudoClass.getPseudoClass("connected")
        val DROP_BEFORE: PseudoClass = PseudoClass.getPseudoClass("drop-before")
        val DROP_AFTER: PseudoClass = PseudoClass.getPseudoClass("drop-after")
    }
}
