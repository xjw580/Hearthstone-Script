package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.hs.app.component.PluginItem
import club.xiaojiawei.hs.app.component.PluginListCell
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.config.pluginLogMarker
import club.xiaojiawei.hs.app.controller.javafx.settings.view.PluginSettingsView
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.plugin.DesktopPluginService
import club.xiaojiawei.hs.app.plugin.PluginManagementSession
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.runtime.loader.PluginCatalog
import club.xiaojiawei.hs.sdk.StrategyDescriptor
import club.xiaojiawei.hs.sdk.config.PluginConfigPage
import club.xiaojiawei.kt.dsl.StyleSize
import club.xiaojiawei.kt.dsl.contextMenu
import club.xiaojiawei.kt.dsl.label
import club.xiaojiawei.kt.ext.setAllChildren
import javafx.animation.AnimationTimer
import javafx.collections.FXCollections
import javafx.collections.transformation.FilteredList
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.geometry.Side
import javafx.scene.control.ListCell
import javafx.scene.input.Clipboard
import javafx.scene.input.ClipboardContent
import java.awt.Desktop
import java.net.URL
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage

/**
 * 新 SDK 插件统一提供策略、可选卡牌规则及自定义设置页面。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginSettingsController : PluginSettingsView(), Initializable, StageHook {
    private val plugins = FXCollections.observableArrayList<PluginItem>()
    private val filteredPlugins = FilteredList(plugins)

    internal var openSession: () -> CompletionStage<PluginManagementSession> = {
        DesktopPluginService.openManagement()
    }
    internal var openDirectory: (Path) -> Unit = { Desktop.getDesktop().open(it.toFile()) }
    private var session: PluginManagementSession? = null
    private var editor: PluginConfigPage? = null
    private var shown = false
    private var loading = false
    private var changingEnabled = false
    private var closing = false
    private var cleanupFailed = false
    private val closed = CompletableFuture<Void>()

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        progressModal.transitionDuration = 0
        pluginListView.items = filteredPlugins
        pluginSearch.textProperty().addListener { _, _, value ->
            val query = value.trim()
            filteredPlugins.setPredicate { plugin ->
                plugin.name.contains(query, ignoreCase = true) ||
                        plugin.id.contains(query, ignoreCase = true) ||
                        plugin.author.contains(query, ignoreCase = true)
            }
            pluginPlaceholder.text = if (query.isEmpty()) "暂无插件" else "未找到匹配的插件"
            if (pluginListView.selectionModel.selectedItem == null) {
                pluginListView.selectionModel.selectFirst()
            }
        }
        strategyListView.setCellFactory {
            object : ListCell<StrategyDescriptor>() {
                override fun updateItem(item: StrategyDescriptor?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = if (empty || item == null) null else item.displayName
                    graphic = null
                }
            }
        }
        strategyListView.selectionModel.selectedItemProperty().addListener { _, _, strategy ->
            strategyName.text = strategy?.displayName.orEmpty()
            strategyModes.setAllChildren(
                when {
                    (strategy == null || strategy.supportedModes.isEmpty()) -> emptyList()
                    else -> strategy.supportedModes.sortedBy { it.ordinal }.map {
                        label {
                            +it.comment
                            styleRadius()
                            styleSuccess(StyleSize.TINY)
                        }
                    }
                })
            strategyIntroduction.text = strategy?.description.orEmpty()
            copyDeckButton.isVisible = strategy?.decks?.isNotEmpty() == true
        }
        copyDeckButton.managedProperty().bind(copyDeckButton.visibleProperty())
        copyDeckButton.isVisible = false
        pluginListView.setCellFactory {
            PluginListCell(
                isPluginEnabled = DesktopPluginService::isPluginEnabled,
                onEnabledChanged = ::toggleEnabled,
                onOpenDirectory = { directory ->
                    try {
                        openDirectory(directory)
                    } catch (failure: Exception) {
                        report("打开插件目录失败", failure)
                    }
                },
            )
        }
        pluginListView.selectionModel.selectedItemProperty().addListener { _, _, plugin -> select(plugin) }
        pluginTabs.tabs.remove(settingsTab)
        pluginTabs.selectionModel.selectedItemProperty().addListener { _, _, tab ->
            if (tab === settingsTab) openEditor()
        }
        updateControls()
    }

    override fun onShown() {
        shown = true
        ensureLoaded()
    }

    override fun onHidden() {
        shown = false
    }

    private fun ensureLoaded() {
        if (!shown || loading || closing || cleanupFailed || session != null) return
        loading = true
        statusLabel.text = ""
        val progressContext = progressModal.show("正在加载策略插件…")
        updateControls()
        object : AnimationTimer() {
            private var firstFrame = true

            override fun handle(now: Long) {
                if (firstFrame) {
                    firstFrame = false
                    return
                }
                stop()
                if (closing) {
                    loading = false
                    progressContext.finish()
                    closeWhenIdle()
                    return
                }
                try {
                    openSession().whenComplete { opened, failure ->
                        runUI {
                            try {
                                if (failure != null) {
                                    report("加载插件失败", failure)
                                } else {
                                    session = opened
                                    if (!closing) {
                                        plugins.setAll(opened.catalog.plugins().values.map { PluginItem(loaded = it) } +
                                                opened.catalog.failedPlugins().map { PluginItem(failure = it) })
                                        statusLabel.text =
                                            "加载成功 ${opened.catalog.plugins().size} 个，加载失败 ${opened.catalog.failedPlugins().size} 个"
                                        pluginListView.selectionModel.selectFirst()
                                    }
                                }
                            } finally {
                                loading = false
                                progressContext.finish()
                                if (closing) closeWhenIdle()
                                updateControls()
                            }
                        }
                    }
                } catch (failure: Throwable) {
                    loading = false
                    progressContext.finish()
                    report("加载插件失败", failure)
                    updateControls()
                }
            }
        }.start()
    }

    private fun select(plugin: PluginItem?) {
        closeEditor()
        if (cleanupFailed) {
            updateControls()
            return
        }
        pluginName.text = plugin?.name.orEmpty()
        pluginVersion.text = plugin?.let { "版本：${it.version}" }.orEmpty()
        pluginAuthor.text = plugin?.let { "作者：${it.author}" }.orEmpty()
        pluginSdk.text = plugin?.let { "SDK：${it.requiredApi ?: "未知"}" }.orEmpty()
        pluginIntroduction.text = plugin?.description.orEmpty()
        pluginTabs.selectionModel.selectFirst()
        strategyListView.items.setAll(plugin?.loaded?.strategyDescriptors()?.values.orEmpty())
        strategyListView.selectionModel.selectFirst()
        if (plugin?.loaded != null && session?.hasEditor(plugin.id) == true) {
            pluginTabs.tabs.add(settingsTab)
        }
        updateControls()
    }

    private fun openEditor() {
        val plugin = pluginListView.selectionModel.selectedItem ?: return
        val opened = session ?: return
        if (editor != null || loading || closing) return
        loading = true
        val progress = progressModal.show("正在打开插件设置…")
        updateControls()
        val opening = try {
            opened.createEditor(plugin.id)
        } catch (failure: Throwable) {
            CompletableFuture.failedFuture(failure)
        }
        opening.whenComplete { page, failure ->
            runUI {
                val current = plugin === pluginListView.selectionModel.selectedItem
                try {
                    if (closing || !current) {
                        page?.close()
                    } else if (failure != null) {
                        pluginTabs.selectionModel.selectFirst()
                        report("配置页加载失败", failure)
                    } else {
                        editor = page
                        settingsContent.children.setAll(page.content())
                    }
                } catch (error: Throwable) {
                    closeEditor()
                    report("配置页加载失败", error)
                } finally {
                    loading = false
                    progress.finish()
                    if (closing) closeWhenIdle()
                    else if (!current && pluginTabs.selectionModel.selectedItem === settingsTab) openEditor()
                    updateControls()
                }
            }
        }
    }

    @FXML
    private fun copyDeck() {
        val decks = strategyListView.selectionModel.selectedItem?.decks.orEmpty()
        val copy = { code: String ->
            val content = ClipboardContent()
            content.putString(code)
            Clipboard.getSystemClipboard().setContent(content)
            notificationManager.showSuccess("卡组代码已复制", 1)
        }
        when (decks.size) {
            0 -> return
            1 -> copy(decks.first().deckCode)
            else -> contextMenu {
                style()
                decks.forEach { deck ->
                    addMenuItem {
                        +deck.name
                        onAction { copy(deck.deckCode) }
                    }
                }
            }.show(copyDeckButton, Side.BOTTOM, 0.0, 0.0)
        }
    }

    private fun toggleEnabled(plugin: PluginItem, enabled: Boolean) {
        if (changingEnabled || plugin.failure != null) return
        val id = plugin.id
        changingEnabled = true
        updateControls()
        DesktopPluginService.setPluginEnabled(id, enabled).whenComplete { changed, failure ->
            runUI {
                changingEnabled = false
                when {
                    failure != null -> report("插件状态保存失败", failure)
                    !changed -> notificationManager.showWarn(PluginCatalog.RUNNING_PLUGIN_DISABLE_MESSAGE, 3)
                    else -> {
                        if (plugin === pluginListView.selectionModel.selectedItem) select(plugin)
                        notificationManager.showSuccess(if (enabled) "插件已启用" else "插件已禁用", 1)
                    }
                }
                pluginListView.refresh()
                updateControls()
            }
        }
    }

    /**
     * 应用退出时释放设置编辑器和管理会话。
     */
    fun closeAsync(): CompletionStage<Void> {
        if (!closing) {
            closing = true
            closeWhenIdle()
        }
        return closed.minimalCompletionStage()
    }

    private fun closeWhenIdle() {
        if (loading) return
        closeEditor()
        plugins.clear()
        val previous = session
        session = null
        if (previous == null) {
            closed.complete(null)
            return
        }
        updateControls()
        previous.closeAsync().whenComplete { _, failure ->
            runUI {
                if (failure != null) {
                    cleanupFailed = true
                    report("插件释放失败，请重新启动应用后重试", failure)
                    closed.completeExceptionally(failure)
                } else {
                    closed.complete(null)
                }
                updateControls()
            }
        }
    }

    private fun closeEditor() {
        val previous = editor
        editor = null
        pluginTabs.tabs.remove(settingsTab)
        settingsContent.children.clear()
        try {
            previous?.close()
        } catch (failure: Throwable) {
            cleanupFailed = true
            report("配置页释放失败，请重新启动应用后重试", failure)
        }
    }

    private fun updateControls() {
        val busy = loading || closing || cleanupFailed || changingEnabled
        pluginListView.isDisable = busy
        pluginSearch.isDisable = busy
    }

    private fun report(title: String, failure: Throwable) {
        var cause = failure
        while (cause is CompletionException && cause.cause != null) cause = cause.cause!!
        notificationManager.showError("$title：${cause.message ?: cause.javaClass.simpleName}", 5)
        log.warn(cause, pluginLogMarker) { title }
    }

}
