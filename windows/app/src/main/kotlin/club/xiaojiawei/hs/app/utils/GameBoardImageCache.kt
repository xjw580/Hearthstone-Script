package club.xiaojiawei.hs.app.utils

import javafx.scene.image.Image

/**
 * 按像素内存限制棋盘图层缓存
 * @author 肖嘉威
 * @date 2026/11/17 22:35
 */
internal class GameBoardImageCache(private val maxBytes: Long = 64L * 1024 * 1024) {
    private val images = LinkedHashMap<Any, Image>(16, 0.75f, true)
    var bytes: Long = 0
        private set
    val size: Int get() = images.size

    fun clear() {
        images.clear()
        bytes = 0
    }

    fun getOrPut(key: Any, create: () -> Image): Image {
        images[key]?.let { return it }
        val image = create()
        val weight = image.width.toLong() * image.height.toLong() * 4
        if (weight > maxBytes) return image
        val iterator = images.entries.iterator()
        while (bytes + weight > maxBytes && iterator.hasNext()) {
            val removed = iterator.next().value
            bytes -= removed.width.toLong() * removed.height.toLong() * 4
            iterator.remove()
        }
        images[key] = image
        bytes += weight
        return image
    }
}
