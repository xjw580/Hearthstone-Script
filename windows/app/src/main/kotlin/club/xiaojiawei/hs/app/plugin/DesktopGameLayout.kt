package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.common.geometry.GameLayoutData
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.LayoutViewport
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/**
 * 为桌面截图与输入读取本地生成的布局数据。
 * @author 肖嘉威
 * @date 2026/12/9 22:55
 */
internal object DesktopGameLayout {
    private data class Stamp(val time: FileTime, val length: Long, val fileKey: Any?)

    private var stamp: Stamp? = null
    private var data: GameLayoutData? = null

    @Synchronized
    fun locator(width: Int, height: Int, layout: VisualLayoutEnum): GameLayoutLocator? {
        if (width <= 0 || height <= 0) return null
        val path = DATA_DIR.resolve(GameLayoutData.RELATIVE_PATH)
        val attributes = try {
            Files.readAttributes(path, BasicFileAttributes::class.java)
        } catch (_: IOException) {
            return null
        }
        val current = Stamp(attributes.lastModifiedTime(), attributes.size(), attributes.fileKey())
        if (stamp != current) {
            data = try {
                Files.newInputStream(path).use(GameLayoutData::read)
            } catch (failure: IOException) {
                log.warn(failure) { "读取游戏布局数据失败" }
                null
            }
            stamp = current
        }
        return data?.locator(layout, LayoutViewport(PixelRect(0, 0, width, height)))
    }
}
