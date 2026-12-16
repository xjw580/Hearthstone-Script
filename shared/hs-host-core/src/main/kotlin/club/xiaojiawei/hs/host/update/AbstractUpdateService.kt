package club.xiaojiawei.hs.host.update

import club.xiaojiawei.hs.common.util.ReleaseVersion
import java.io.IOException
import java.io.File
import java.io.InterruptedIOException

enum class ReleasePlatformEnum {
    WINDOWS,
    ANDROID,
}

data class ReleaseUpdate(
    val version: String,
    val notesMarkdown: String,
    val fileName: String,
    val downloadUrl: String,
    val pageUrl: String,
)

/**
 * 查询宿主更新并下载发布文件。
 * @author 肖嘉威
 * @date 2026/11/30 20:19
 */
abstract class AbstractUpdateService<H>(
    private val platform: ReleasePlatformEnum,
    private val connections: ReleaseDownloader.ConnectionFactory,
    private val moveFile: ReleaseDownloader.MoveFile,
) {
    fun findUpdate(
        installed: String,
        repository: AbstractRepository,
        preview: Boolean = false,
    ): ReleaseUpdate? {
        val windows = platform == ReleasePlatformEnum.WINDOWS
        val includePreview = windows && preview
        val releases = if (windows && !includePreview && repository is CustomRepository) {
            sequenceOf(repository.latestRelease(connections)).filterNotNull()
        } else {
            repository.releases(connections, paged = !windows || repository !is CustomRepository)
        }
        val (release, version) = releases.mapNotNull { release ->
            val version = ReleaseVersion.parse(release.tag) ?: return@mapNotNull null
            if (release.draft || (!includePreview && (release.preview || version.preview))) null else release to version
        }.maxByOrNull { it.second } ?: return null
        val current = ReleaseVersion.parse(installed) ?: throw IOException("无法解析已安装版本 $installed")
        if (version <= current) return null
        val displayVersion = if (windows) "v${version.number}" else version.number
        val fileName = packageFileName(displayVersion)
        val address = release.assets[fileName] ?: if (repository is CustomRepository) {
            repository.downloadUrl(release.tag, fileName)
        } else {
            throw IOException("发布缺少 $fileName")
        }
        return ReleaseUpdate(
            displayVersion, release.notes, fileName, repository.assetUrl(address),
            repository.pageUrl(release.tag, fileName)
        )
    }

    fun download(update: ReleaseUpdate, destination: File, progress: ReleaseDownloader.Progress) {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("下载已取消")
        ReleaseDownloader.download(update.downloadUrl, destination, connections, moveFile, progress)
    }

    protected abstract fun packageFileName(version: String): String

    fun errorMessage(failure: Exception): String {
        val causes = generateSequence<Throwable>(failure) { it.cause }
        return when {
            causes.any { it is javax.net.ssl.SSLException } -> {
                val mismatch = causes.any {
                    val message = it.message.orEmpty()
                    listOf(
                        "wrong_version_number", "wrong version number", "unrecognized ssl message",
                        "not an ssl", "unable to parse tls packet"
                    ).any { hint -> message.contains(hint, true) }
                }
                if (mismatch) "HTTPS 协议不匹配，请核对更新源协议和端口" else "HTTPS 连接失败，请检查证书和服务器配置"
            }

            causes.any { it is java.net.UnknownHostException } -> "无法解析更新源域名"
            causes.any { it is java.net.SocketTimeoutException } -> "连接更新源超时"
            else -> failure.localizedMessage ?: "无法连接更新源"
        }
    }

    abstract fun install(file: File, host: H)
}
