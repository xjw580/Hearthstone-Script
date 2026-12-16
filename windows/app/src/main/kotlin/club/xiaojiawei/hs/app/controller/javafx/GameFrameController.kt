package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.component.GameFramePane
import club.xiaojiawei.hs.app.component.GameFramePreview
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.plugin.Adb
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import javafx.animation.AnimationTimer
import javafx.beans.binding.Bindings
import javafx.event.EventHandler
import javafx.fxml.FXML
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import java.util.concurrent.Future

/**
 * @author 肖嘉威
 * @date 2025/8/21 10:18
 */
class GameFrameController : StageHook {
    @FXML
    protected lateinit var addMenu: MenuButton

    @FXML
    protected lateinit var previewScroll: ScrollPane

    @FXML
    protected lateinit var previewsPane: GameFramePane

    @FXML
    protected lateinit var emptyLabel: Label

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    private val previews = linkedMapOf<String?, GameFramePreview>()
    private var devices = emptyList<Adb.Device>()
    private var deviceNotice = "正在读取 ADB 设备"
    private var discoveryTask: Future<*>? = null
    private var draggedPreview: GameFramePreview? = null
    private var insertionTarget: GameFramePreview? = null

    @Volatile
    private var discovery = 0L

    private val renderer = object : AnimationTimer() {
        override fun handle(now: Long) {
            previews.values.forEach(GameFramePreview::render)
        }
    }

    private val dragHandler = EventHandler<MouseEvent> { event ->
        val source = draggedPreview ?: return@EventHandler
        val target = findInsertionTarget(event, source)
        if (insertionTarget !== target) insertionTarget?.showInsertion(null)
        insertionTarget = target
        target?.showInsertion(isAfter(event, target))
        event.consume()
    }

    private val dropHandler = EventHandler<MouseEvent> { event ->
        val source = draggedPreview ?: return@EventHandler
        if (event.button != MouseButton.PRIMARY) return@EventHandler
        val target = findInsertionTarget(event, source)
        clearDrag()
        if (target != null) movePreview(source, target, isAfter(event, target))
        event.consume()
    }

    @FXML
    private fun initialize() {
        emptyLabel.visibleProperty().bind(Bindings.isEmpty(previewsPane.children))
        refreshSources()
    }

    @FXML
    private fun refreshSources() {
        val windows = sourceItem("Windows", "Windows", null)
        val addAll = MenuItem("添加所有").apply {
            isDisable = windows.isDisable && devices.all { it.serial in previews }
            setOnAction {
                addPreview("Windows", null)
                devices.forEach { addPreview(it.previewTitle(), it.serial) }
            }
        }
        val items = mutableListOf(addAll, SeparatorMenuItem(), windows, SeparatorMenuItem())
        if (devices.isEmpty()) {
            items += MenuItem(deviceNotice).apply { isDisable = true }
        } else {
            devices.forEach { device ->
                val title = device.previewTitle()
                val text = if (device.model == null) title else "$title (${device.serial})"
                items += sourceItem(text, title, device.serial)
            }
        }
        addMenu.items.setAll(items)
    }

    private fun Adb.Device.previewTitle() = "安卓 · ${model ?: serial}"

    private fun sourceItem(text: String, title: String, serial: String?) = MenuItem(text).apply {
        isDisable = previews.containsKey(serial)
        setOnAction { addPreview(title, serial) }
    }

    private fun addPreview(title: String, serial: String?) {
        if (previews.containsKey(serial)) return
        val preview = GameFramePreview(title, serial, ::layoutPreviews, ::showInputError) { removePreview(serial) }
        previews[serial] = preview
        enableReordering(preview)
        previewsPane.children.add(preview)
        layoutPreviews()
        preview.start()
    }

    private fun showInputError(message: String) {
        notificationManager.showError("手动控制已关闭", message, 4)
    }

    private fun removePreview(serial: String?) {
        val preview = previews.remove(serial) ?: return
        if (preview === draggedPreview || preview === insertionTarget) clearDrag()
        preview.close()
        previewsPane.children.remove(preview)
        layoutPreviews()
    }

    private fun enableReordering(preview: GameFramePreview) {
        preview.enableReordering({ draggedPreview = preview }) { offset ->
            val children = previewsPane.children
            val target = children.getOrNull(children.indexOf(preview) + offset) ?: return@enableReordering
            movePreview(preview, target, offset > 0)
        }
    }

    private fun findInsertionTarget(event: MouseEvent, source: GameFramePreview): GameFramePreview? =
        generateSequence(event.pickResult.intersectedNode) { it.parent }
            .filterIsInstance<GameFramePreview>()
            .firstOrNull { it !== source && it.parent === previewsPane }

    private fun isAfter(event: MouseEvent, target: GameFramePreview): Boolean =
        target.sceneToLocal(event.sceneX, event.sceneY).x >= target.width / 2

    private fun clearDrag() {
        draggedPreview = null
        insertionTarget?.showInsertion(null)
        insertionTarget = null
    }

    private fun movePreview(source: GameFramePreview, target: Node, after: Boolean) {
        val children = previewsPane.children
        val order = children.toMutableList()
        order.remove(source)
        val insertionIndex = order.indexOf(target) + if (after) 1 else 0
        order.add(insertionIndex, source)
        if (order != children) children.setAll(order)
    }

    private fun layoutPreviews() {
        previewScroll.isFitToHeight = previews.values.singleOrNull()?.isAutoSized == true
        previewsPane.requestLayout()
    }

    private fun discoverDevices(owner: Long) = go {
        while (owner == discovery) {
            val result = runCatching { Adb.listDevices() }
            runUI {
                if (owner == discovery) {
                    val found = result.getOrDefault(emptyList())
                    val notice = if (result.isSuccess) "等待已授权的安卓设备" else "读取 ADB 设备失败"
                    if (found != devices || notice != deviceNotice) {
                        devices = found
                        deviceNotice = notice
                        if (addMenu.isShowing) refreshSources()
                    }
                }
            }
            try {
                Thread.sleep(2000)
            } catch (_: InterruptedException) {
                return@go
            }
        }
    }

    override fun onShown() {
        discoveryTask = discoverDevices(++discovery)
        previewScroll.scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, dragHandler)
        previewScroll.scene.addEventFilter(MouseEvent.MOUSE_RELEASED, dropHandler)
        renderer.start()
    }

    override fun onHiding() {
        discovery++
        discoveryTask?.cancel(true)
        discoveryTask = null
        renderer.stop()
        previewScroll.scene.removeEventFilter(MouseEvent.MOUSE_DRAGGED, dragHandler)
        previewScroll.scene.removeEventFilter(MouseEvent.MOUSE_RELEASED, dropHandler)
        clearDrag()
        previews.values.forEach(GameFramePreview::close)
        previews.clear()
        previewsPane.children.clear()
    }
}
