package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.bean.CommentedGameRect
import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.common.geometry.*
import club.xiaojiawei.hs.runtime.visual.PageControls
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * 页面控件坐标配置
 * @author 肖嘉威
 * @date 2026/10/28 21:39
 */
class PageClickSettings(val directory: Path = DATA_DIR.resolve("visual-templates/large-screen/page-controls")) {
    private val coordinatesLog = VisualConfirmationLog(ConfigEnum.LOG_PAGE_CONTROL_COORDINATES)
    private val invalidControls = mutableMapOf<Path, Set<String>>()

    init {
        Files.createDirectories(directory)
    }

    fun read(ref: PageControlRef): GameRect? = rect(ref).takeIf { it.isValid() }

    internal fun regions(ref: PageControlRef): List<GameRect> {
        val definition = runtimeControl(ref) ?: return emptyList()
        return (listOfNotNull(definition.rect) + definition.additionalRects).map(::GameRect)
    }

    fun rect(ref: PageControlRef): GameRect {
        val control = runtimeControl(ref)
        val rect = control?.rect
        if (rect == null) {
            coordinatesLog.report(ref.id, "坐标未配置")
            return GameRect.INVALID
        }
        coordinatesLog.report(
            ref.id,
            "${control.label}，${control.coordinateSpace}，坐标=[${rect.left}, ${rect.right}, ${rect.top}, ${rect.bottom}]"
        )
        return CommentedGameRect(rect.left, rect.right, rect.top, rect.bottom, control.label, rect.angleDegrees)
    }

    fun coordinateSpace(ref: PageControlRef): PageCoordinateSpaceEnum =
        control(ref)?.coordinateSpace ?: PageCoordinateSpaceEnum.CONTENT_CENTER

    fun settingsButton(geometry: ClientGeometry): Pixel =
        DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)
            ?.control(PageControls.Common.SETTINGS.id, GameLayoutLocator.SceneEnum.OVERLAY)?.clickPoint
            ?.let { Pixel(it.x, it.y) } ?: throw ConfirmationRejected("无法定位设置按钮")

    fun status(ref: PageControlRef): ConfigurationStatus = try {
        val definition = control(ref)
        when {
            definition?.coordinateSpace == PageCoordinateSpaceEnum.PROJECTED ->
                ConfigurationStatus(ConfigurationStateEnum.READY, "使用游戏布局投影")
            definition?.rect == null -> ConfigurationStatus(ConfigurationStateEnum.UNCONFIGURED, "未配置")
            else -> ConfigurationStatus(ConfigurationStateEnum.READY, "已配置")
        }
    } catch (failure: IOException) {
        ConfigurationStatus(ConfigurationStateEnum.INVALID, failure.message.orEmpty())
    }

    internal fun path(ref: PageControlRef): Path = directory.resolve(PageControlSettings.fileName(ref.id))

    @Synchronized
    private fun runtimeControl(ref: PageControlRef): PageControlDefinition? {
        val file = path(ref)
        val failures = mutableSetOf<String>()
        val definition = control(ref) { failures += it.message ?: it.javaClass.simpleName }
        val previous = if (failures.isEmpty()) invalidControls.remove(file) else invalidControls.put(file, failures)
        for (reason in failures - previous.orEmpty()) {
            log.warn { "忽略无效控件：${file.fileName}，$reason" }
        }
        return definition
    }

    internal fun control(ref: PageControlRef, onInvalid: (IOException) -> Unit = { throw it }): PageControlDefinition? {
        val path = path(ref)
        if (!Files.exists(path)) return null
        return Files.newBufferedReader(path).use {
            PageControlSettings.read(it, path.fileName.toString(), onInvalid)
        }.controls.firstOrNull { it.id == ref.id }
    }

    companion object {
        val shared by lazy { PageClickSettings() }
    }
}
