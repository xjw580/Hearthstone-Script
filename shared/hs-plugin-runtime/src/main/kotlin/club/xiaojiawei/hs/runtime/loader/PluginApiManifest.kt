/**
 * @author 肖嘉威
 * @date 2026/10/24
 */
package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.ApiVersion
import club.xiaojiawei.hs.sdk.PluginDescriptor
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.*
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.Manifest

/** 仅读取 plugin.jar 元数据，不解析类或调用插件代码。 */
data class PluginApiManifest(val requiredApi: ApiVersion) {
    fun requiredApi() = requiredApi
    fun requireSupportedBy(host: ApiVersion) {
        require(
            host.supports(requiredApi)
        ) { "Plugin requires SDK " + requiredApi + "; host provides SDK " + host }
    }

    fun requireMatches(descriptor: PluginDescriptor) {
        val declared = descriptor.requiredApi()
        require(requiredApi == declared) { "Plugin manifest SDK " + requiredApi + " differs from descriptor SDK " + declared }
    }

    companion object {
        const val API_MAJOR: String = "Hearthstone-Api-Major"
        const val API_MIN_REVISION: String = "Hearthstone-Api-Min-Revision"
        private const val MAX_MANIFEST_BYTES = 65536

        /**
         * SDK 要求必须出现在清单主节中；元数据缺失时拒绝插件包，不猜测旧版 API。
         */
        @Throws(IOException::class)
        fun read(pluginJar: Path?): PluginApiManifest {
            Objects.requireNonNull<Path?>(pluginJar, "pluginJar")
            return readArchive(pluginJar!!.toFile())
        }

        /**
         * 从含插件清单的 JAR 读取已有 SDK 契约，适用于字节码由平台加载的插件包。
         */
        @Throws(IOException::class)
        fun readArchive(archive: File): PluginApiManifest {
            JarFile(archive, false).use { jar ->
                val count =
                    jar.stream().filter { entry: JarEntry? -> JarFile.MANIFEST_NAME == entry!!.getName() }.count()
                if (count != 1L) throw IOException("plugin.jar must contain exactly one META-INF/MANIFEST.MF with SDK requirements")
                val entry = jar.getJarEntry(JarFile.MANIFEST_NAME)
                if (entry.getSize() > MAX_MANIFEST_BYTES) throw IOException("Plugin manifest exceeds 64 KiB")
                val buffer = ByteArray(MAX_MANIFEST_BYTES + 1)
                val size = jar.getInputStream(entry).use { stream ->
                    var offset = 0
                    while (offset < buffer.size) {
                        val countRead = stream.read(buffer, offset, buffer.size - offset)
                        if (countRead < 0) break
                        offset += countRead
                    }
                    offset
                }
                if (size > MAX_MANIFEST_BYTES) throw IOException("Plugin manifest exceeds 64 KiB")
                val bytes = buffer.copyOf(size)
                Companion.rejectDuplicateMainAttributes(bytes)
                val manifest = Manifest(ByteArrayInputStream(bytes))
                val attributes = manifest.getMainAttributes()
                val major: Int = versionNumber(attributes.getValue(API_MAJOR), API_MAJOR)
                val revision: Int = versionNumber(attributes.getValue(API_MIN_REVISION), API_MIN_REVISION)
                return PluginApiManifest(ApiVersion(major, revision))
            }
        }

        @Throws(IOException::class)
        private fun versionNumber(value: String?, field: String): Int {
            if (value == null) throw IOException("Missing required plugin manifest attribute: " + field)
            val pattern = if (field == API_MIN_REVISION) "0|[1-9][0-9]*" else "[1-9][0-9]*"
            if (!value.matches(pattern.toRegex())) throw IOException("Invalid plugin manifest version number: $field")
            try {
                return value.toInt()
            } catch (error: NumberFormatException) {
                throw IOException("Plugin manifest integer overflows: " + field, error)
            }
        }

        @Throws(IOException::class)
        private fun rejectDuplicateMainAttributes(bytes: ByteArray) {
            // 属性名和行边界均为 ASCII；合法的字节折行可能切开 UTF-8 字符，Manifest 会先展开再解码。
            val text = String(bytes, StandardCharsets.ISO_8859_1)
            val names: MutableSet<String?> = HashSet<String?>()
            var previousAttribute = false
            for (line in text.split("\\r\\n|\\n|\\r".toRegex()).toTypedArray()) {
                if (line.isEmpty()) break
                if (line.get(0) == ' ') {
                    if (!previousAttribute) throw IOException("Plugin manifest continuation has no attribute")
                    continue
                }
                val colon = line.indexOf(':')
                if (colon <= 0) throw IOException("Malformed plugin manifest attribute")
                val name = line.substring(0, colon).lowercase()
                if (!names.add(name)) throw IOException("Duplicate plugin manifest attribute: " + name)
                previousAttribute = true
            }
        }
    }
}
