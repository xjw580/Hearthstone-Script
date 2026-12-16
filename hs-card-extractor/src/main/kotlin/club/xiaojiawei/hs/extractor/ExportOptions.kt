/**
 * 定义导出选项及可复用导出文件的读写规则。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** 复用有效的已有输出；设为 false 时重新生成原画及资料文件。 */
data class ExportOptions(
    val skipExisting: Boolean = true,
    val consumerCount: Int = 2,
    val queueCapacity: Int = 2
) {
    init {
        require(consumerCount > 0) { "consumerCount must be positive" }
        require(queueCapacity > 0) { "queueCapacity must be positive" }
    }
}

internal object ExportFiles {
    val mapper = ObjectMapper()

    fun writeJson(path: Path, value: Any, skipExisting: Boolean): Boolean {
        val bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(value)
        if (skipExisting && Files.isRegularFile(path) && Files.size(path) == bytes.size.toLong() &&
            bytes.contentEquals(Files.readAllBytes(path))) return false
        val temporary = path.resolveSibling("${path.fileName}.tmp")
        Files.write(temporary, bytes)
        Files.move(temporary, path, REPLACE_EXISTING)
        return true
    }

    fun digest(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun sourceStamp(path: Path): String = if (Files.isRegularFile(path))
        "${Files.size(path)}:${Files.getLastModifiedTime(path)}" else "missing"
}

/** 仅当输入相同且内容一致时，才复用这两个资料文件。 */
internal class InformationExportCache(private val output: Path, private val fingerprint: String) {
    private val path = output.resolve(".cards-info-cache.json")
    private val previous = try {
        ExportFiles.mapper.readTree(path.toFile())
    } catch (_: IOException) { null }
    private val files = linkedMapOf<String, Map<String, Any>>()

    fun reusable(name: String): Boolean {
        val cached = previous ?: return false
        if (cached.path("fingerprint").asText() != fingerprint) return false
        val file = output.resolve(name)
        val entry = cached.path("files").path(name)
        return Files.isRegularFile(file) && entry.path("size").asLong(-1) == Files.size(file) &&
            entry.path("sha256").asText() == ExportFiles.digest(file)
    }

    fun record(name: String) {
        val file = output.resolve(name)
        files[name] = mapOf("size" to Files.size(file), "sha256" to ExportFiles.digest(file))
    }

    fun save() {
        ExportFiles.writeJson(path, mapOf("fingerprint" to fingerprint, "files" to files), skipExisting = true)
    }
}
