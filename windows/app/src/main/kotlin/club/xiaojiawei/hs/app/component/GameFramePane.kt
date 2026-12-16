package club.xiaojiawei.hs.app.component

import javafx.geometry.Orientation
import javafx.scene.Node
import javafx.scene.layout.Pane

/**
 * 游戏画面的换行布局
 * @author 肖嘉威
 * @date 2026/12/8 21:12
 */
class GameFramePane : Pane() {
    override fun getContentBias(): Orientation = Orientation.HORIZONTAL

    override fun computePrefHeight(width: Double): Double = arrange(width)

    override fun layoutChildren() {
        arrange(width, height, place = true)
    }

    private fun arrange(availableWidth: Double, availableHeight: Double = 0.0, place: Boolean = false): Double {
        val previews = getManagedChildren<Node>().filterIsInstance<GameFramePreview>()
        if (previews.isEmpty()) return 0.0

        val width = availableWidth.coerceAtLeast(0.0)
        val columns = ((width + GAP) / (MIN_AUTO_WIDTH + GAP)).toInt().coerceIn(1, previews.size)
        val autoWidth = (width - (columns - 1) * GAP) / columns
        val autoHeight = if (previews.size == 1) availableHeight else autoWidth * 9 / 16 + 36.0

        var x = 0.0
        var y = 0.0
        var rowHeight = 0.0
        for (preview in previews) {
            val size = preview.layoutSize(autoWidth, autoHeight, width)
            if (x > 0 && x + size.width - width > 0.000001) {
                x = 0.0
                y += rowHeight + GAP
                rowHeight = 0.0
            }
            if (place) preview.resizeRelocate(x, y, size.width, size.height)
            x += size.width + GAP
            rowHeight = maxOf(rowHeight, size.height)
        }
        return y + rowHeight
    }

    private companion object {
        const val MIN_AUTO_WIDTH = 280.0
        const val GAP = 5.0
    }
}
