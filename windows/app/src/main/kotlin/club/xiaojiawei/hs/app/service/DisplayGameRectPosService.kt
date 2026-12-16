package club.xiaojiawei.hs.app.service

import javafx.beans.value.ChangeListener
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.vision.RegionOverlay
import club.xiaojiawei.hs.vision.VisualRegionReporter
import club.xiaojiawei.hs.vision.outlineRuns
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil

/**
 * @author 肖嘉威
 * @date 2025/3/24 17:21
 */
object DisplayGameRectPosService : Service<Boolean>() {
    private const val RECT_THICKNESS = 2f

    private val overlay = RegionOverlay<GameRect>(this, ::redraw)

    @Synchronized
    fun replaceVisual(width: Int, height: Int, regions: List<PixelRect>) {
        if (!DisplayVisualRegionService.enabled || ScriptStatus.testMode || !CSystemDll.INSTANCE.isConnected()) return
        val coordinates = CoordinateTransform.viewport(width, height)
        overlay.show(regions.map { GameRect(coordinates.normalize(it)) }, visual = true)
    }

    fun clearVisual() = overlay.clear(control = false, visual = true)

    internal fun show(width: Int, height: Int, bounds: PixelRect?) {
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0) return
        show(GameRect(CoordinateTransform.viewport(width, height).normalize(bounds)))
    }

    @Synchronized
    fun show(gameRect: GameRect) {
        if (!isRunning || !CSystemDll.INSTANCE.isConnected()) {
            return
        }
        overlay.show(listOf(gameRect), visual = false)
    }

    @Synchronized
    private fun redraw() {
        if (!CSystemDll.INSTANCE.isConnected()) {
            return
        }
        CSystemDll.INSTANCE.clearPresentDraw()
        val bounds = ScriptStatus.readGameRect(ScriptStatus.gameHWND) ?: return
        val coordinates = CoordinateTransform.viewport(bounds.right - bounds.left, bounds.bottom - bounds.top)
        for ((gameRect, visual, alpha) in overlay.frame) {
            fun draw(x: Float, y: Float, w: Float, h: Float, filled: Boolean) {
                CSystemDll.INSTANCE.drawPresentRect(
                    x, y, w, h, RECT_THICKNESS, filled,
                    if (visual) 0f else 1f, if (visual) 1f else 0f, if (visual) 1f else 0f, alpha,
                )
            }

            fun drawPixels(rect: PixelRect, filled: Boolean) {
                draw(rect.left.toFloat(), rect.top.toFloat(), rect.width.toFloat(), rect.height.toFloat(), filled)
            }

            val pixels = coordinates.pixelRect(gameRect.relativeRect())
            if (pixels.angleDegrees == 0.0) {
                drawPixels(pixels, false)
            } else {
                pixels.outlineRuns().forEach { drawPixels(it, true) }
            }
        }
    }

    override fun execStart(): Boolean {
        overlay.clear(control = true, visual = false)
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_GAME_RECT_POS, true)
        return true
    }

    override fun execStop(): Boolean {
        overlay.clear(control = true, visual = false)
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_GAME_RECT_POS, false)
        return true
    }

    override fun getStatus(value: Boolean?): Boolean = value ?: ConfigUtil.getBoolean(ConfigEnum.DISPLAY_GAME_RECT_POS)
}

object DisplayVisualRegionService : Service<Boolean>() {
    @Volatile
    var enabled = false
        private set

    private val sink = VisualRegionReporter(DisplayGameRectPosService::replaceVisual)
    val reporter get() = sink.takeIf { enabled }

    private val workListener = ChangeListener<Boolean> { _, _, working ->
        if (!working) DisplayGameRectPosService.clearVisual()
    }

    override fun execStart(): Boolean {
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_VISUAL_REGIONS, true)
        WorkRuleListener.addWorkStatusListener(workListener)
        enabled = true
        return true
    }

    override fun execStop(): Boolean {
        enabled = false
        WorkRuleListener.removeWorkStatusListener(workListener)
        DisplayGameRectPosService.clearVisual()
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_VISUAL_REGIONS, false)
        return true
    }

    override fun getStatus(value: Boolean?): Boolean = value ?: ConfigUtil.getBoolean(ConfigEnum.DISPLAY_VISUAL_REGIONS)
}
