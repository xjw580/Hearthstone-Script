package club.xiaojiawei.hs.host.update

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.net.HttpURLConnection

data class PublishedRelease(
    val tag: String,
    val preview: Boolean = false,
    val draft: Boolean = false,
    val notes: String = "",
    val assets: Map<String, String> = emptyMap(),
)

/**
 * 读取发布仓库的版本和附件。
 * @author 肖嘉威
 * @date 2024/5/23 19:18
 */
abstract class AbstractRepository(
    val source: ReleaseRepositoryEnum,
    private val project: String,
    private val host: String = source.domain,
    private val owner: String = source.owner,
) {
    protected val listUrl get() = source.releaseListUrl(host, owner, project)

    fun downloadUrl(tag: String, fileName: String) = source.downloadUrl(tag, fileName, host, owner, project)

    fun assetUrl(address: String): String {
        val uri = runCatching { URI(address) }.getOrNull()
        if (uri?.host == null) throw IOException("更新文件地址无效")
        if (!uri.scheme.equals("https", true) &&
            !(uri.scheme.equals("http", true) && listUrl.startsWith("http://"))
        ) {
            throw IOException("此更新源的文件地址必须使用 HTTPS")
        }
        return address
    }

    open fun pageUrl(tag: String, fileName: String) = source.releasePageUrl(tag, project)

    fun releases(open: ReleaseDownloader.ConnectionFactory, paged: Boolean = true): Sequence<PublishedRelease> =
        sequence {
            var page = 1
            do {
                val address = if (paged) "$listUrl?per_page=100&page=$page" else listUrl
                val entries = read(address, open)
                if (!entries.isArray) throw IOException("发布列表格式无效")
                for (entry in entries) yield(parse(entry))
                page++
            } while (paged && entries.size() == 100)
        }

    protected fun latest(open: ReleaseDownloader.ConnectionFactory): PublishedRelease? {
        val entry = read("$listUrl/latest", open)
        return if (entry.isNull || entry.isMissingNode) null else parse(entry)
    }

    private fun read(address: String, open: ReleaseDownloader.ConnectionFactory): JsonNode {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("查询更新已取消")
        val connection = ReleaseDownloader.openResponse(open, address, -1)
        return try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw IOException("更新源请求失败（HTTP $status）")
            connection.inputStream.use { mapper.readTree(it) ?: throw IOException("发布信息为空") }
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(entry: JsonNode): PublishedRelease {
        val tag = entry.get("tag_name")?.textValue() ?: throw IOException("发布信息缺少标签")
        val assets = buildMap {
            for (asset in entry.path("assets")) {
                val name = asset.path("name").textValue() ?: continue
                val url = asset.path("browser_download_url").textValue() ?: continue
                if (url.isNotBlank()) putIfAbsent(name, url)
            }
        }
        return PublishedRelease(
            tag, entry.path("prerelease").asBoolean(), entry.path("draft").asBoolean(),
            entry.path("body").asText(""), assets
        )
    }

    companion object {
        private val mapper = ObjectMapper()

        fun of(source: ReleaseRepositoryEnum, host: String, owner: String, project: String): AbstractRepository =
            when (source) {
                ReleaseRepositoryEnum.GITHUB -> GithubRepository(project)
                ReleaseRepositoryEnum.GITEE -> GiteeRepository(project)
                ReleaseRepositoryEnum.CUSTOM -> CustomRepository(host, owner, project)
            }
    }
}
