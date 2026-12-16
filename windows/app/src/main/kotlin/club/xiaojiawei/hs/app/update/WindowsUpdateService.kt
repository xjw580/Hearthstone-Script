package club.xiaojiawei.hs.app.update

import club.xiaojiawei.hs.app.consts.ARG_PAUSE
import club.xiaojiawei.hs.app.consts.ARG_PID
import club.xiaojiawei.hs.app.consts.PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.UPDATE_FILE
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.utils.NetUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.host.update.*
import java.io.File
import java.net.HttpURLConnection
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 查询 Windows 发布并下载安装包。
 * @author 肖嘉威
 * @date 2026/11/30 20:21
 */
internal class WindowsUpdateService(
    connections: ReleaseDownloader.ConnectionFactory = ReleaseDownloader.ConnectionFactory { NetUtil.buildConnection(it) as HttpURLConnection },
) : AbstractUpdateService<File>(
    ReleasePlatformEnum.WINDOWS,
    connections,
    { partial, target -> Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) },
) {
    override fun packageFileName(version: String) = Release().apply { tagName = version }.fileName()

    override fun install(file: File, host: File) {
        val mainProgram =
            host.listFiles()?.find { it.name == "$PROGRAM_NAME.exe" || it.name == "$PROGRAM_NAME-native.exe" }
        val command = mutableListOf(
            SystemUtil.findExeFile(UPDATE_FILE).getOrThrow().absolutePath, "update",
            "$ARG_PID${ProcessHandle.current().pid()}", "$ARG_PAUSE${PauseStatus.isPause}"
        )
        if (mainProgram != null) command.add("--main-program=${mainProgram.absolutePath}")
        command.add(file.absolutePath)
        command.add(host.absolutePath)
        ProcessBuilder(command).start()
    }
}
