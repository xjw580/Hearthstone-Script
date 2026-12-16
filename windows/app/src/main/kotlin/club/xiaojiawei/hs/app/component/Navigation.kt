package club.xiaojiawei.hs.app.component

import club.xiaojiawei.kt.dsl.config
import club.xiaojiawei.kt.dsl.vbox
import javafx.animation.KeyFrame
import javafx.animation.KeyValue
import javafx.animation.Timeline
import javafx.beans.DefaultProperty
import javafx.collections.FXCollections
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.scene.control.ScrollPane
import javafx.scene.control.TitledPane
import javafx.scene.control.ToggleButton
import javafx.scene.control.ToggleGroup
import javafx.scene.input.MouseButton
import javafx.scene.layout.BorderPane
import javafx.scene.layout.StackPane
import javafx.util.Duration

/**
 * 左侧目录与右侧内容滚动导航
 * @author 肖嘉威
 * @date 2026/10/30 23:31
 */
@DefaultProperty("sections")
class Navigation : BorderPane() {
    /**
     * 按展示顺序排列的内容分组，目录标题取自分组标题；可直接在 FXML 中声明。
     */
    val sections: ObservableList<TitledPane> = FXCollections.observableArrayList()

    /**
     * 是否允许双击目录项展开或收起对应分组，默认开启。
     */
    var doubleClickToggleEnabled: Boolean = true

    /**
     * 是否显示左侧目录；隐藏时内容区域占满可用宽度。
     */
    var showNavigationBar: Boolean = true
        set(value) {
            field = value
            left = if (value) navigationBar else null
        }

    /**
     * 右侧分组内容布局。
     */
    private val content = vbox { alignCenter() }

    /**
     * 承载右侧内容的滚动容器。
     */
    private val scrollPane = ScrollPane(content).config {
        styleClass("scroll-pane-item")
    }

    /**
     * 左侧目录布局。
     */
    private val navigationBar = vbox {
        pickOnBounds(false)
        alignTopLeft()
        translate(0.0, -10.0)
        styled {
            padding(40.0, 0.0, 0.0, 20.0)
            spacing(15.0)
        }
    }

    /**
     * 目录按钮的互斥选中组。
     */
    private val navigation = ToggleGroup()

    /**
     * 动画期间保持目标目录选中，避免途经分组触发切换。
     */
    private var forbidSetToggle = false

    /**
     * 点击目录时使用的滚动动画。
     */
    private val animation = Timeline().apply {
        setOnFinished { forbidSetToggle = false }
    }

    init {
        // 目录独占左侧宽度，内容在剩余区域内居中。
        left = navigationBar
        center = scrollPane
        sections.addListener(ListChangeListener { rebuildSections() })
        // 再次点击已选中的目录项时仍保持选中。
        navigation.selectedToggleProperty().addListener { _, old, selected ->
            if (selected == null && !forbidSetToggle) navigation.selectToggle(old)
        }
        scrollPane.vvalueProperty().addListener { _, _, value ->
            if (forbidSetToggle) return@addListener
            val scrollableHeight = content.height - scrollPane.viewportBounds.height
            val offset = value.toDouble() * scrollableHeight
            // 选中视口顶部所在分组；滚动到底部时选中最后一组。
            val index = if (value.toDouble() >= 1.0) {
                sections.lastIndex
            } else {
                sections.indexOfLast { it.parent.boundsInParent.minY <= offset + 1.0 }.coerceAtLeast(0)
            }
            navigation.selectToggle(navigation.toggles.getOrNull(index))
        }
    }

    /**
     * 根据分组列表重建目录和内容，并回到顶部。
     */
    private fun rebuildSections() {
        animation.stop()
        forbidSetToggle = true
        navigation.toggles.clear()
        content.children.setAll(sections.map { StackPane(it).apply {
            maxWidth = USE_PREF_SIZE
        } })
        // 目录按钮与内容节点使用相同顺序，便于滚动时同步选中项。
        navigationBar.children.setAll(sections.map { pane ->
            ToggleButton().apply {
                textProperty().bind(pane.textProperty())
                styleClass.add("navigationBar")
                toggleGroup = navigation
                setOnMouseClicked { event ->
                    if (doubleClickToggleEnabled && event.button == MouseButton.PRIMARY &&
                        event.clickCount == 2 && pane.isCollapsible
                    ) {
                        pane.isExpanded = !pane.isExpanded
                    }
                }
                setOnAction {
                    val scrollableHeight = content.height - scrollPane.viewportBounds.height
                    if (scrollableHeight > 0) {
                        // 将分组顶部位置换算为滚动比例，末尾分组最多滚动到底部。
                        val targetV = (pane.parent.boundsInParent.minY / scrollableHeight).coerceIn(0.0, 1.0)
                        val sourceV = scrollPane.vvalue
                        // 连续点击时终止上一次动画，从当前位置滚动到新的目标。
                        animation.stop()
                        animation.keyFrames.setAll(
                            KeyFrame(Duration.ZERO, KeyValue(scrollPane.vvalueProperty(), sourceV)),
                            KeyFrame(Duration.millis(200.0), KeyValue(scrollPane.vvalueProperty(), targetV))
                        )
                        forbidSetToggle = true
                        animation.play()
                    }
                    isSelected = true
                }
            }
        })
        scrollPane.vvalue = 0.0
        navigation.selectToggle(navigation.toggles.firstOrNull())
        forbidSetToggle = false
    }
}
