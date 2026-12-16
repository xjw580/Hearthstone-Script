package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.PixelRect
import org.opencv.core.Rect

/**
 * 上报一次视觉检测在完整画面中采样的区域。
 * @author 肖嘉威
 * @date 2026/12/4 15:58
 */
fun interface VisualRegionReporter {
    fun replace(width: Int, height: Int, regions: List<PixelRect>)
}

inline fun <T> VisualRegionReporter?.collectRegions(
    width: Int, height: Int, detect: (((Rect) -> Unit)?) -> T,
): T = collectPixelRegions(width, height) { record ->
    detect(record?.let { sink -> { rect -> sink(PixelRect(rect.x, rect.y, rect.x + rect.width, rect.y + rect.height)) } })
}

inline fun <T> VisualRegionReporter?.collectPixelRegions(
    width: Int, height: Int, detect: (((PixelRect) -> Unit)?) -> T,
): T {
    if (this == null) return detect(null)
    val regions = linkedSetOf<PixelRect>()
    try {
        return detect { rect -> regions.add(rect) }
    } finally {
        replace(width, height, regions.toList())
    }
}
