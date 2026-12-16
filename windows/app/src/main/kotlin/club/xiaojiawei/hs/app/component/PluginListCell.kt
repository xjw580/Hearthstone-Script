package club.xiaojiawei.hs.app.component

import club.xiaojiawei.hs.runtime.loader.LoadedStrategyPlugin
import club.xiaojiawei.hs.runtime.loader.PluginLoadFailure
import club.xiaojiawei.hs.runtime.loader.PluginSdkStatusEnum
import club.xiaojiawei.kt.dsl.*
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.Label
import javafx.scene.control.ListCell
import javafx.scene.control.MenuItem
import javafx.scene.paint.Color
import java.nio.file.Files
import java.nio.file.Path

/**
 * 插件列表项组件。
 * @author 肖嘉威
 * @date 2026/11/5 21:33
 */
class PluginListCell(
    private val isPluginEnabled: (String) -> Boolean,
    private val onEnabledChanged: (PluginItem, Boolean) -> Unit,
    private val onOpenDirectory: (Path) -> Unit,
) : ListCell<PluginItem>() {
    private val nameLabel = label {
        styled {
            fontWeight(FontWeight.BOLD)
        }
        settings {
            textFillProperty().bind(this@PluginListCell.textFillProperty())
        }
    }
    private val versionLabel = label {
        opacity(0.65)
        settings {
            textFillProperty().bind(this@PluginListCell.textFillProperty())
        }
    }
    private val authorLabel = label {
        opacity(0.65)
        settings {
            textFillProperty().bind(this@PluginListCell.textFillProperty())
        }
    }
    private val sdkLabel = label {
        style(styleSize = StyleSize.TINY)
        styleRadius()
    }
    private val details = hbox {
        spacing(12.0)
        alignBottomLeft()
        addAll(versionLabel, authorLabel, sdkLabel)
    }.also {
        it.alignment = Pos.CENTER_LEFT
    }
    private val failureLabel = Label().apply {
        textFill = Color.RED
        isWrapText = true
        managedProperty().bind(visibleProperty())
    }
    private val information = vbox {
        spacing(6.0)
        hgrowAlways()
        minSize(w = 0.0)
        addAll(nameLabel, details, failureLabel)
    }
    private val enabledCheckBox = checkBox {
        val instance = instance()
        styleMain()
        onAction {
            item?.let { pluginItem ->
                onEnabledChanged(pluginItem, instance.isSelected)
            }
        }
    }
    private val row = hbox {
        spacing(12.0)
        alignTopLeft()
        addAll(information, enabledCheckBox)
    }.also {
        it.prefWidthProperty().bind(widthProperty().subtract(24.0))
    }
    private lateinit var openDirectoryItem: MenuItem
    private val menu = contextMenu {
        style()
        addMenuItem {
            openDirectoryItem = instance()
            +"打开所在目录"
            onAction {
                item?.directory?.let { directory ->
                    onOpenDirectory(directory)
                }
            }
        }
    }

    init {
        padding = Insets(12.0)
    }

    override fun updateItem(item: PluginItem?, empty: Boolean) {
        super.updateItem(item, empty)
        text = null
        contextMenu = if (empty || item == null) null else menu
        graphic = if (empty || item == null) null else row.also {
            val enabled = item.failure == null && isPluginEnabled(item.id)
            nameLabel.text = item.name
            versionLabel.text = item.version
            authorLabel.text = item.author
            information.opacity = if (enabled) 1.0 else 0.45
            enabledCheckBox.isSelected = enabled
            enabledCheckBox.isDisable = item.failure != null
            failureLabel.isVisible = item.failure != null
            failureLabel.text = item.errorText
            openDirectoryItem.isDisable = item.directory == null
            val api = item.requiredApi
            sdkLabel.text = if (api == null) "未知" else "$api"
            val sdkStyleClass = when (PluginSdkStatusEnum.of(api)) {
                PluginSdkStatusEnum.UNKNOWN -> null
                PluginSdkStatusEnum.ERROR -> "label-ui-error"
                PluginSdkStatusEnum.WARNING -> "label-ui-warn"
                PluginSdkStatusEnum.SUCCESS -> "label-ui-success"
            }
            val currentSdkStyleClass = sdkLabel.styleClass.firstOrNull {
                it == "label-ui-warn" || it == "label-ui-success" || it == "label-ui-error"
            }
            if (currentSdkStyleClass != sdkStyleClass) {
                currentSdkStyleClass?.let { sdkLabel.styleClass.remove(it) }
                sdkStyleClass?.let { sdkLabel.styleClass.add(it) }
            }
        }
    }
}

/**
 * 插件列表中可用实例或加载失败的条目。
 */
class PluginItem(val loaded: LoadedStrategyPlugin? = null, val failure: PluginLoadFailure? = null) {
    private val descriptor = loaded?.descriptor() ?: failure?.descriptor
    val id = descriptor?.id.orEmpty()
    val name = descriptor?.name ?: failure?.packagePath?.fileName?.toString() ?: failure?.source.orEmpty()
    val version = descriptor?.version.orEmpty()
    val author = descriptor?.author.orEmpty()
    val description = descriptor?.description.orEmpty()
    val requiredApi = failure?.requiredApi ?: descriptor?.requiredApi()
    val directory: Path? = loaded?.packagePath() ?: failure?.packagePath ?: loaded?.let {
        val location = it.plugin().javaClass.protectionDomain.codeSource?.location ?: return@let null
        if (location.protocol != "file") return@let null
        val path = Path.of(location.toURI())
        if (Files.isDirectory(path)) path else path.parent
    }
    val errorText = failure?.let {
        generateSequence(it.error) { error -> error.cause }.joinToString("\n") { error ->
            error.message ?: error.javaClass.simpleName
        }
    }.orEmpty()
}
