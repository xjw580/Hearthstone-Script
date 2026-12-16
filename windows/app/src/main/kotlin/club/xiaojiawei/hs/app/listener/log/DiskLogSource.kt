package club.xiaojiawei.hs.app.listener.log

import java.nio.file.Files
import java.nio.file.Path

/**
 * 持有当前磁盘日志来源及读取游标，将游戏重启产生的目录变化作为正常来源切换。
 * 调用方按 sourceChanged 清空解析状态，按 opened 回放新来源；同一消费者串行调用。
 *
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class DiskLogSource : AutoCloseable {
    data class Change(val sourceChanged: Boolean, val opened: Boolean)

    private var selectedPath: Path? = null
    var file: DiskLogFile? = null
        private set

    fun select(source: Path?): Change {
        val path = source?.toAbsolutePath()?.normalize()
        val changed = path != selectedPath
        if (changed) {
            close()
            selectedPath = path
        }
        if (file != null || path == null || Files.notExists(path)) {
            return Change(changed, false)
        }
        file = DiskLogFile(path.toString())
        return Change(changed, true)
    }

    override fun close() {
        file?.close()
        file = null
        selectedPath = null
    }
}