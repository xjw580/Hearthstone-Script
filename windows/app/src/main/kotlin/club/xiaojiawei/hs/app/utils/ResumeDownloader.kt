package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.bean.DownloaderParam
import club.xiaojiawei.hs.app.interfaces.Downloader
import club.xiaojiawei.hs.host.update.ReleaseDownloader
import java.io.File
import java.net.HttpURLConnection
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 支持断点续传的下载器
 * @author 肖嘉威
 * @date 2025/6/5 11:28
 */
class ResumeDownloader internal constructor(
    val urlStr: String,
    val outputPath: String,
    private val connectionFactory: (String) -> HttpURLConnection,
) : Downloader {
    constructor(urlStr: String, outputPath: String) : this(
        urlStr, outputPath, { NetUtil.buildConnection(it) as HttpURLConnection },
    )

    var progress: Double = 0.0

    var totalSize: Long = 0L

    var downloadedBytes: Long = 0L

    @Volatile
    private var downloadThread: Thread? = null

    override fun download(
        downloaderParam: DownloaderParam,
    ) {
        downloadThread = Thread.currentThread()
        progress = 0.0
        totalSize = -1L
        downloadedBytes = 0L
        try {
            ReleaseDownloader.download(
                urlStr,
                File(outputPath),
                { connectionFactory(it) },
                { partial, target -> Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) },
                { received, total ->
                    downloadedBytes = received
                    totalSize = total
                    val current = if (total > 0) received * 100.0 / total else 0.0
                    if (current >= 100.0 || current - progress > downloaderParam.callbackProgressStep) {
                        downloaderParam.downloadingCallback?.invoke(current, received, total)
                        progress = current
                    }
                },
            )
        } finally {
            downloadThread = null
        }
    }

    override fun pause() {
        downloadThread?.interrupt()
    }
}
