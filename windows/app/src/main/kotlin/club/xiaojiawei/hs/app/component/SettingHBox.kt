package club.xiaojiawei.hs.app.component

import club.xiaojiawei.hs.app.bean.SettingItem
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.service.SettingsSearchService
import club.xiaojiawei.hs.app.utils.getBoolean
import javafx.animation.*
import javafx.beans.DefaultProperty
import javafx.beans.value.ChangeListener
import javafx.collections.ObservableList
import javafx.fxml.FXML
import javafx.fxml.FXMLLoader
import javafx.scene.Group
import javafx.scene.Node
import javafx.scene.Scene
import javafx.scene.control.Label
import javafx.scene.layout.*
import javafx.scene.paint.Color
import javafx.scene.text.Text
import javafx.util.Duration

/**
 * 设置项组件
 * @author 肖嘉威
 * @date 2026/1/28
 */
@DefaultProperty("content")
class SettingHBox : StackPane() {

    private var sceneListener: ChangeListener<Scene>? = null
    private var focusBeforeLoading: Node? = null
    private var loadingRequested = false
    private var loadingFade: FadeTransition? = null

    @FXML
    private lateinit var row: HBox
    @FXML
    private lateinit var nameText: Text
    @FXML
    private lateinit var tipNode: TipNode
    @FXML
    private lateinit var betaTag: BetaTag
    @FXML
    private lateinit var contentBox: HBox
    @FXML
    private lateinit var loadingMessage: Label
    @FXML
    private lateinit var loadingPercentage: Label
    @FXML
    private lateinit var loadingIco: Group
    @FXML
    private lateinit var loadingOverlay: HBox

    private val loadingAnimation by lazy {
        RotateTransition(Duration.seconds(1.0), loadingIco).apply {
            byAngle = 360.0
            cycleCount = Animation.INDEFINITE
            interpolator = Interpolator.EASE_BOTH
        }
    }

    /**
     * 显示当前设置项的加载遮罩；progress 为 0～1，未设置时不显示百分比。
     */
    fun showLoading(text: String, progress: Double? = null) {
        updateLoadingText(text)
        updateLoadingProgress(progress)
        if (loadingRequested) return
        loadingRequested = true
        if (!loadingOverlay.isVisible) {
            loadingOverlay.opacity = 0.0
            val focusOwner = scene?.focusOwner
            if (generateSequence(focusOwner) { it.parent }.any { it === row }) {
                focusBeforeLoading = focusOwner
                requestFocus()
            }
        }
        loadingOverlay.isVisible = true
        loadingAnimation.play()
        requestLayout()
        fadeLoadingOverlay(1.0)
    }

    fun updateLoadingText(text: String) {
        loadingMessage.text = text
    }

    /**
     * 更新 0～1 的进度，传入 null 隐藏百分比。
     */
    fun updateLoadingProgress(progress: Double?) {
        loadingPercentage.text = progress?.let { "${(it.coerceIn(0.0, 1.0) * 100).toInt()}%" }.orEmpty()
        loadingPercentage.isVisible = progress != null
    }

    fun hideLoading() {
        if (!loadingRequested) return
        loadingRequested = false
        fadeLoadingOverlay(0.0)
    }

    private fun fadeLoadingOverlay(targetOpacity: Double) {
        val opacity = loadingOverlay.opacity
        loadingFade?.stop()
        loadingOverlay.opacity = opacity
        loadingFade = FadeTransition(Duration.millis(250.0), loadingOverlay).apply {
            fromValue = opacity
            toValue = targetOpacity
            interpolator = Interpolator.EASE_BOTH
            setOnFinished {
                if (loadingFade !== this) return@setOnFinished
                loadingFade = null
                if (loadingRequested) return@setOnFinished
                loadingOverlay.isVisible = false
                loadingAnimation.stop()
                val previousFocusOwner = focusBeforeLoading
                focusBeforeLoading = null
                if (scene?.focusOwner === this@SettingHBox) {
                    previousFocusOwner?.takeIf { it.scene === scene }?.requestFocus()
                }
            }
        }
        loadingFade?.play()
    }

    override fun layoutChildren() {
        super.layoutChildren()
        loadingOverlay.resizeRelocate(0.0, 0.0, width, height)
    }

    init {
        FXMLLoader(javaClass.getResource("/fxml/component/SettingHBox.fxml")).apply {
            setRoot(this@SettingHBox)
            setController(this@SettingHBox)
            load<Any>()
        }
        row.disableProperty().bind(loadingOverlay.visibleProperty())
        if (ConfigEnum.ENABLE_SETTINGS_SEARCH_SERVICE.getBoolean()) {
            sceneListener = ChangeListener<Scene> { _, _, newScene ->
                if (newScene != null) {
                    registerSettingItem()
                    sceneProperty().removeListener(sceneListener)
                    sceneListener = null
                }
            }
            sceneProperty().addListener(sceneListener)
        }
    }

    var name: String
        get() = nameText.text
        set(value) {
            nameText.text = value
        }

    var tip: String
        get() = tipNode.text
        set(value) {
            tipNode.apply {
                text = value
                if (value.isNotBlank()) {
                    isVisible = true
                    isManaged = true
                }
            }
        }

    var beta: Boolean
        get() = betaTag.isVisible
        set(value) {
            betaTag.apply {
                isVisible = value
                isManaged = value
            }
        }

    /*注册到搜索服务*/
    var registerSearchService: Boolean = true

    /** 所属选项卡 */
    var tabWindow: WindowEnum? = null

    /** 所属分组 */
    var group: String = ""

    /** 关联的设置项对象 */
    var settingItem: SettingItem? = null

    /** 高亮动画 */
    private var highlightTimeline: Timeline? = null

    /** 高亮颜色 */
    private val highlightColor = Color.rgb(248, 218, 154, 1.0)

    val content: ObservableList<Node>
        get() = contentBox.children

    /**
     * 高亮动画效果
     */
    fun highlight() {
        highlightTimeline?.stop()
        val originalBackground = background
        highlightTimeline = Timeline(
            KeyFrame(
                Duration.ZERO,
                KeyValue(backgroundProperty(), Background(BackgroundFill(highlightColor, CornerRadii(4.0), null)))
            ),
            KeyFrame(
                Duration.millis(200.0),
                KeyValue(backgroundProperty(), Background(BackgroundFill(highlightColor, CornerRadii(4.0), null)))
            ),
            KeyFrame(
                Duration.millis(400.0),
                KeyValue(backgroundProperty(), originalBackground)
            ),
            KeyFrame(
                Duration.millis(600.0),
                KeyValue(backgroundProperty(), Background(BackgroundFill(highlightColor, CornerRadii(4.0), null)))
            ),
            KeyFrame(
                Duration.millis(800.0),
                KeyValue(backgroundProperty(), originalBackground)
            ),
            KeyFrame(
                Duration.millis(1000.0),
                KeyValue(backgroundProperty(), Background(BackgroundFill(highlightColor, CornerRadii(4.0), null)))
            ),
            KeyFrame(
                Duration.millis(1200.0),
                KeyValue(backgroundProperty(), originalBackground)
            )
        ).apply {
            play()
        }
    }

    /**
     * 注册设置项到搜索服务
     */
    private fun registerSettingItem() {
        if (registerSearchService) {
            tabWindow?.let {
                val item = SettingItem(
                    name = name,
                    description = tip,
                    tabWindow = it,
                    groupName = group,
                    node = this
                )
                settingItem = item
                SettingsSearchService.register(item)
            }
        }
    }
}
