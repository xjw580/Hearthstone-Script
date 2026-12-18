package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.app.bean.SettingItem
import club.xiaojiawei.hs.app.component.SettingHBox
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.controller.javafx.settings.view.SettingsView
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.getBoolean
import club.xiaojiawei.hs.app.utils.getString
import club.xiaojiawei.kt.ext.runUILater
import javafx.fxml.Initializable
import javafx.scene.Node
import javafx.scene.Parent
import javafx.scene.control.ScrollPane
import javafx.scene.control.Tab
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyCodeCombination
import javafx.scene.input.KeyCombination
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import java.io.Closeable
import java.net.URL
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/**
 * @author 肖嘉威
 * @date 2023/10/14 12:43
 */
class SettingsController : SettingsView(), Initializable, StageHook {

    private var progressContext: ProgressModal.ProgressContext? = null

    /*确保在initialize中调用*/
    private val windowMap by lazy {
        mapOf(
            buildWindowPair(WindowEnum.INIT_SETTINGS, initTab),
            buildWindowPair(WindowEnum.ADVANCED_SETTINGS, advancedTab),
            buildWindowPair(WindowEnum.ACCOUNT_MANAGEMENT, accountManagementTab),
            buildWindowPair(WindowEnum.PLUGIN_SETTINGS, pluginTab),
            buildWindowPair(WindowEnum.STRATEGY_SETTINGS, strategyTab),
            buildWindowPair(WindowEnum.CONFIRMATION_SETTINGS, confirmationTab),
            buildWindowPair(WindowEnum.CARD_CATALOG_SETTINGS, cardCatalogTab),
            buildWindowPair(WindowEnum.DEVELOPER_SETTINGS, developerTab),
            buildWindowPair(WindowEnum.ABOUT, aboutTab),
        )
    }

    private fun buildWindowPair(windowEnum: WindowEnum, tab: Tab): Pair<WindowEnum, Tab> {
        tab.text = windowEnum.title
        return windowEnum to tab.apply { properties[windowKey] = windowEnum }
    }

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        windowMap
        refreshDeveloperTab()
        tabPane.selectionModel.selectedItemProperty()
            .addListener { _, _, newValue ->
                newValue?.let(::loadTab)
            }
        initSearch()
    }

    internal fun refreshDeveloperTab() {
        if (ConfigEnum.DEVELOPER_OPTIONS_UNLOCKED_VERSION.getString() != BuildInfo.VERSION) {
            tabPane.tabs.remove(developerTab)
            return
        }
        if (developerTab in tabPane.tabs) return
        tabPane.tabs.add(tabPane.tabs.indexOf(aboutTab), developerTab)
        if (rootPane.scene != null && ConfigEnum.ENABLE_SETTINGS_SEARCH_SERVICE.getBoolean()) {
            runUILater { ensureTabLoaded(developerTab) }
        }
    }

    private fun initSearch() {
        if (ConfigEnum.ENABLE_SETTINGS_SEARCH_SERVICE.getBoolean()) {
            progressContext = progressModal.show("搜索服务启用中...")
            searchField.onItemSelected = { item ->
                navigateToSetting(item)
            }

            // Ctrl+F 快捷键聚焦搜索框
            rootPane.sceneProperty().addListener { _, _, newScene ->
                newScene?.accelerators?.put(
                    KeyCodeCombination(KeyCode.F, KeyCombination.CONTROL_DOWN)
                ) {
                    searchField.requestSearchFocus()
                    searchField.showHistory()
                }
            }
        } else {
            searchField.isVisible = false
            searchField.isManaged = false
        }

    }

    override fun onShown() {
        super.onShown()
        refreshDeveloperTab()
        if (ConfigEnum.ENABLE_SETTINGS_SEARCH_SERVICE.getBoolean()) {
            runUILater {
                try {
                    initSearchService
                } finally {
                    progressContext?.finish()
                    progressContext = null
                }
            }
        }
        loadTab(tabPane.selectionModel.selectedItem)
        System.gc()
    }

    /**
     * 导航到指定的设置项
     */
    private fun navigateToSetting(item: SettingItem) {
        // 切换到对应的选项卡
        val tab = visibleTab(item.tabWindow)
        if (tab != null) {
            tabPane.selectionModel.select(tab)

            // 延迟执行滚动，确保Tab内容已加载
            runUILater {
                when {
                    // 优先使用 node 直接定位
                    item.node != null -> {
                        scrollToNode(tab.content, item.node)
                    }
                    // 兼容旧模式：通过 ID 定位
                    item.scrollTargetId != null -> {
                        scrollToTarget(tab.content, item.scrollTargetId)
                    }
                }
            }
        }
    }

    /**
     * 滚动到指定节点
     */
    private fun scrollToNode(content: Node?, targetNode: Node) {
        if (content == null) return

        val scrollPane = findScrollPane(content) ?: return
        val contentNode = scrollPane.content ?: return

        runUILater {
            // 获取节点在 ScrollPane 内容中的位置
            val boundsInContent = targetNode.localToScene(targetNode.boundsInLocal)
            val contentBoundsInScene = contentNode.localToScene(contentNode.boundsInLocal)

            if (boundsInContent != null && contentBoundsInScene != null) {
                val relativeY = boundsInContent.minY - contentBoundsInScene.minY
                val viewportHeight = scrollPane.viewportBounds.height
                val contentHeight = (contentNode as? Region)?.height ?: return@runUILater

                if (contentHeight > viewportHeight) {
                    val targetY = (relativeY - viewportHeight / 3) / (contentHeight - viewportHeight)
                    scrollPane.vvalue = targetY.coerceIn(0.0, 1.0)
                }

                // 播放高亮动画
                if (targetNode is SettingHBox) {
                    targetNode.highlight()
                }
            }
        }
    }

    /**
     * 滚动到目标节点
     */
    private fun scrollToTarget(content: Node?, targetId: String) {
        if (content == null) return

        // 查找ScrollPane和目标节点
        val scrollPane = findScrollPane(content)
        val targetNode = content.lookup("#$targetId")

        if (scrollPane != null && targetNode != null) {
            val contentNode = scrollPane.content
            if (contentNode is VBox) {
                runUILater {
                    val bounds = targetNode.boundsInParent
                    val viewportHeight = scrollPane.viewportBounds.height
                    val contentHeight = contentNode.height

                    if (contentHeight > viewportHeight) {
                        val targetY = bounds.minY / (contentHeight - viewportHeight)
                        scrollPane.vvalue = targetY.coerceIn(0.0, 1.0)
                    }
                }
            }
        }
    }

    /**
     * 递归查找ScrollPane
     */
    private fun findScrollPane(node: Node?): ScrollPane? {
        if (node == null) return null
        if (node is ScrollPane) return node

        if (node is Parent) {
            for (child in node.childrenUnmodifiable) {
                val result = findScrollPane(child)
                if (result != null) return result
            }
        }
        return null
    }

    private fun visibleTab(window: WindowEnum): Tab? = windowMap[window]?.takeIf { it in tabPane.tabs }

    fun showTab(window: WindowEnum) {
        visibleTab(window)?.let {
            tabPane.selectionModel.select(it)
        }
    }

    fun loadTab(windowEnum: WindowEnum) {
        visibleTab(windowEnum)?.let(::loadTab)
    }

    private val initSearchService by lazy {
        listOf(
            WindowEnum.INIT_SETTINGS,
            WindowEnum.ADVANCED_SETTINGS,
            WindowEnum.STRATEGY_SETTINGS,
            WindowEnum.CONFIRMATION_SETTINGS,
            WindowEnum.DEVELOPER_SETTINGS,
        ).forEach { window -> visibleTab(window)?.let(::ensureTabLoaded) }
    }

    private var currentTab: Tab? = null

    private val windowKey = "window"
    private val controllerKey = "controller"

    override fun onHidden() {
        super.onHidden()
        (currentTab?.properties?.get(controllerKey) as? StageHook)?.onHidden()
    }

    /**
     * 应用退出时释放已加载的设置页面。
     */
    fun closeAsync(): CompletionStage<Void> {
        tabPane.tabs.mapNotNull { it.properties[controllerKey] as? Closeable }.forEach { it.close() }
        return (pluginTab.properties[controllerKey] as? PluginSettingsController)?.closeAsync()
            ?: CompletableFuture.completedFuture(null)
    }

    private fun loadTab(tab: Tab) {
        ensureTabLoaded(tab)
        (currentTab?.properties?.get(controllerKey) as? StageHook)?.onHidden()
        currentTab = tab
        (tab.properties[controllerKey] as? StageHook)?.onShown()
    }

    private fun ensureTabLoaded(tab: Tab) {
        if (tab !in tabPane.tabs) return
        val windowEnum = tab.properties[windowKey]
        if (windowEnum is WindowEnum && tab.content == null) {
            val loader = WindowUtil.getLoader(windowEnum)
            tab.content = loader.load()
            val controller = loader.getController<Any>()
            tab.properties[controllerKey] = controller
            WindowUtil.addEventHook(tab.content, controller)
        }
    }

}
