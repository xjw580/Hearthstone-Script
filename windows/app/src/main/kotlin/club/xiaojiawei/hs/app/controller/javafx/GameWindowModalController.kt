package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.app.utils.toHWND
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import javafx.animation.AnimationTimer
import javafx.event.EventHandler
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.Cursor
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.AnchorPane
import javafx.scene.layout.Pane
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import javafx.scene.text.Text
import javafx.stage.Popup
import java.net.URL
import java.util.*
import kotlin.math.abs
import kotlin.math.min

/**
 * @author 肖嘉威
 * @date 2025/2/6 13:23
 */
class GameWindowModalController : Initializable, StageHook {

    @FXML
    protected lateinit var rootPane: AnchorPane

    private var tracker: AnimationTimer? = null

    private var rectangle: Pane? = null
    private var selectionStart: Pair<Double, Double>? = null

    var onRegionSelected: ((GameRect) -> Unit)? = null

    override fun initialize(p0: URL?, p1: ResourceBundle?) {
        addMouseEventListener()
    }

    private fun buildRectangle(): Pane {
        return StackPane().apply rectangle@{
            cursor = Cursor.MOVE
            children.add(Text((rootPane.children.size + 1).toString()).apply {
                isManaged = false
                style = "-fx-fill: white"
            })
            style = "-fx-border-color: red;-fx-border-width: 2"
            var startX = 0.0
            var startY = 0.0
            onMousePressed = EventHandler { event ->
                if (event.button === MouseButton.PRIMARY) {
                    startX = event.sceneX
                    startY = event.sceneY
                } else if (event.button === MouseButton.SECONDARY) {
                    val popup = Popup().apply popup@{
                        content.add(VBox().apply {
                            style = "-fx-background-color:white;-fx-effect:default-common-effect;-fx-padding:2;"
                            children.addAll(
                                StackPane(Text("删除")).apply {
                                    styleClass.addAll("bg-hover-ui", "radius-ui")
                                    style = "-fx-padding:5 10 5 10"
                                    onMouseClicked = EventHandler { event ->
                                        rootPane.children.remove(this@rectangle)
                                        (this@popup).hide()
                                    }
                                },
                            )
                        })
                        isAutoHide = true
                    }
                    popup.show(rootPane.scene.window, event.screenX, event.screenY)
                }
                event.consume()
            }
            onMouseDragged = EventHandler { event ->
                if (event.button === MouseButton.PRIMARY) {
                    val offsetX = event.sceneX - startX
                    val offsetY = event.sceneY - startY
                    val e = {
                        prefWidth += offsetX
                    }
                    val w = {
                        prefWidth -= offsetX
                        AnchorPane.setLeftAnchor(this, AnchorPane.getLeftAnchor(this) + offsetX)
                    }
                    val s = {
                        prefHeight += offsetY
                    }
                    val n = {
                        prefHeight -= offsetY
                        AnchorPane.setTopAnchor(this, AnchorPane.getTopAnchor(this) + offsetY)
                    }
                    when (cursor) {
                        Cursor.MOVE -> {
                            AnchorPane.setLeftAnchor(this, AnchorPane.getLeftAnchor(this) + event.sceneX - startX)
                            AnchorPane.setTopAnchor(this, AnchorPane.getTopAnchor(this) + event.sceneY - startY)
                        }

                        Cursor.E_RESIZE -> {
                            e()
                        }

                        Cursor.W_RESIZE -> {
                            w()
                        }

                        Cursor.S_RESIZE -> {
                            s()
                        }

                        Cursor.N_RESIZE -> {
                            n()
                        }

                        Cursor.NW_RESIZE -> {
                            n()
                            w()
                        }

                        Cursor.SW_RESIZE -> {
                            s()
                            w()
                        }

                        Cursor.NE_RESIZE -> {
                            n()
                            e()
                        }

                        Cursor.SE_RESIZE -> {
                            s()
                            e()
                        }
                    }
                    startX = event.sceneX
                    startY = event.sceneY
                }
                event.consume()
            }
            onMouseMoved = EventHandler { event ->
                val sceneX = event.sceneX
                val sceneY = event.sceneY
                val left = AnchorPane.getLeftAnchor(this)
                val top = AnchorPane.getTopAnchor(this)
                val right = left + width
                val bottom = top + height
                val range = 5
                cursor = if (abs(sceneX - left) < range && abs(sceneY - top) < range) {
                    Cursor.NW_RESIZE
                } else if (abs(sceneX - left) < range && abs(sceneY - bottom) < range) {
                    Cursor.SW_RESIZE
                } else if (abs(sceneX - right) < range && abs(sceneY - top) < range) {
                    Cursor.NE_RESIZE
                } else if (abs(sceneX - right) < range && abs(sceneY - bottom) < range) {
                    Cursor.SE_RESIZE
                } else if (abs(sceneX - right) < range) {
                    Cursor.E_RESIZE
                } else if (abs(sceneX - left) < range) {
                    Cursor.W_RESIZE
                } else if (abs(sceneY - top) < range) {
                    Cursor.N_RESIZE
                } else if (abs(sceneY - bottom) < range) {
                    Cursor.S_RESIZE
                } else {
                    Cursor.MOVE
                }
            }
            onMouseReleased
        }
    }

    private fun addMouseEventListener() {
        rootPane.onMousePressed = EventHandler { event: MouseEvent ->
            if (event.button !== MouseButton.PRIMARY) return@EventHandler
            if (onRegionSelected != null) rootPane.children.clear()
            selectionStart = event.sceneX to event.sceneY
            rectangle = buildRectangle()
            rootPane.children.add(rectangle)
            AnchorPane.setLeftAnchor(rectangle, event.sceneX)
            AnchorPane.setTopAnchor(rectangle, event.sceneY)
        }
        rootPane.onMouseDragged = EventHandler { event: MouseEvent ->
            rectangle ?: return@EventHandler
            if (onRegionSelected != null) {
                val (startX, startY) = selectionStart ?: return@EventHandler
                val endX = event.sceneX.coerceIn(0.0, rootPane.width)
                val endY = event.sceneY.coerceIn(0.0, rootPane.height)
                AnchorPane.setLeftAnchor(rectangle, min(startX, endX))
                AnchorPane.setTopAnchor(rectangle, min(startY, endY))
                rectangle?.prefWidth = abs(endX - startX)
                rectangle?.prefHeight = abs(endY - startY)
                return@EventHandler
            }
            val startY = AnchorPane.getTopAnchor(rectangle)
            val startX = AnchorPane.getLeftAnchor(rectangle)
            rectangle?.prefWidth = min(event.sceneX - startX, rootPane.width - startX)
            rectangle?.prefHeight = min(event.sceneY - startY, rootPane.height - startY)
        }
        rootPane.onMouseReleased = EventHandler { event ->
            if (event.button == MouseButton.PRIMARY && onRegionSelected != null) {
                val selected = rectangle ?: return@EventHandler
                if (selected.prefWidth <= 0 || selected.prefHeight <= 0) return@EventHandler
                val left = AnchorPane.getLeftAnchor(selected)
                val top = AnchorPane.getTopAnchor(selected)
                onRegionSelected?.invoke(
                    GameRect(
                        left / rootPane.width - 0.5,
                        (left + selected.prefWidth) / rootPane.width - 0.5,
                        top / rootPane.height - 0.5,
                        (top + selected.prefHeight) / rootPane.height - 0.5
                    )
                )
            }
        }
    }

    override fun onShown() {
        val window = rootPane.scene.window
        val game = GameUtil.findGameHWND() ?: return window.hide()
        val overlay = window.toHWND()
        val client = WinDef.RECT()
        val origin = WinDef.POINT()
        val current = WinDef.RECT()
        tracker = object : AnimationTimer() {
            override fun handle(now: Long) {
                val api = User32.INSTANCE
                origin.x = 0
                origin.y = 0
                if (User32ExDll.INSTANCE.IsIconic(game) || !api.GetClientRect(game, client) ||
                    client.right <= 0 || client.bottom <= 0 || !User32ExDll.INSTANCE.ClientToScreen(game, origin) ||
                    !api.GetWindowRect(overlay, current)
                ) {
                    window.hide()
                    return
                }
                if (current.left == origin.x && current.top == origin.y &&
                    current.right == origin.x + client.right && current.bottom == origin.y + client.bottom
                ) return
                api.SetWindowPos(
                    overlay, null, origin.x, origin.y, client.right, client.bottom,
                    WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE,
                )
            }
        }.also { it.start() }
    }

    fun clearGameRect() {
        runUI {
            rootPane.children.clear()
        }
    }

    fun gameRectSize(): Int {
        return rootPane.children.size
    }

    fun removeFirstGameRect() {
        runUI {
            rootPane.children.removeFirst()
        }
    }

    fun drawGameRect(gameRect: GameRect) {
        val usableW = rootPane.width
        val usableH = rootPane.height
        val middleH = usableH / 2
        val middleW = usableW / 2
        runUI {
            rootPane.children.add(
                StackPane().apply {
                    AnchorPane.setLeftAnchor(this, (gameRect.left * usableW + middleW))
                    AnchorPane.setTopAnchor(this, (gameRect.top * usableH + middleH))
                    prefWidth = (gameRect.right - gameRect.left) * usableW
                    prefHeight = (gameRect.bottom - gameRect.top) * usableH
                    style = "-fx-border-color:red"
                }
            )
        }
    }

    override fun onHidden() {
        tracker?.stop()
        tracker = null
        onRegionSelected = null
        CSystemDll.INSTANCE.topWindow(ScriptStatus.gameHWND, false)
    }

    fun setOpacity(opacity: Double) {
        rootPane.style = "-fx-background-color: rgba(0,0,0,${opacity})"
    }

}
