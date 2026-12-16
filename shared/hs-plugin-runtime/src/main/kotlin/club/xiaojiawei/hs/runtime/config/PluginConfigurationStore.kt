package club.xiaojiawei.hs.runtime.config

import club.xiaojiawei.hs.sdk.config.ConfigSnapshot
import club.xiaojiawei.hs.sdk.config.PluginConfig
import club.xiaojiawei.hs.sdk.ConfigView
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * 插件配置文件存储。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginConfigurationStore internal constructor(
    path: Path,
    private val executor: Executor,
    private val replaceAtomically: (Path, Path) -> Unit,
) {

    constructor(path: Path, executor: Executor) : this(path, executor, { temporary, destination ->
        Files.move(temporary, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        Unit
    })

    private val requestedPath = path.toAbsolutePath().normalize().also {
        require(it.fileName != null) { "A configuration file path is required" }
    }

    @Volatile
    private var committed: ConfigSnapshot? = null

    /**
     * 读取文件；文件不存在时返回版本零及空配置。
     */
    fun load(): CompletionStage<ConfigSnapshot> = background {
        withFileLock { file ->
            val loaded = readDisk(file)
            committed = loaded
            loaded
        }
    }

    /**
     * 最后一次成功加载或保存的快照；首次成功前为 null。
     */
    fun snapshot(): ConfigSnapshot? = committed

    val view: ConfigView = ConfigView { checkNotNull(committed) { "配置尚未加载" }.values }

    fun edit(onSaved: () -> Unit = {}): PluginConfig = PluginConfig(view.snapshot()) { values ->
        save(values).thenApply { onSaved(); Unit }
    }

    fun saveAndNotify(
        pluginId: String,
        values: Map<String, String>,
        onConfigChanged: () -> Unit,
    ): CompletionStage<Unit> = save(values).thenApply {
        try {
            onConfigChanged()
            log.info(pluginLog, "插件配置已保存: {}", pluginId)
        } catch (failure: Exception) {
            log.warn(pluginLog, "配置已保存，插件配置通知失败: $pluginId", failure)
        }
    }

    fun save(values: Map<String, String>): CompletionStage<ConfigSnapshot> {
        val submitted = java.util.Map.copyOf(values)
        return background {
            withFileLock { file ->
                val current = readDisk(file)
                val next = ConfigSnapshot(Math.addExact(current.revision, 1L), submitted)
                writeAtomically(file, encode(next))
                committed = next
                next
            }
        }
    }

    private fun writeAtomically(file: Path, bytes: ByteArray) {
        Files.createDirectories(file.parent)
        val temporary = Files.createTempFile(file.parent, ".plugin-config-", ".tmp")
        try {
            FileChannel.open(temporary, WRITE, TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            // 不回退到非原子替换；文件系统不支持时保留原文件。
            replaceAtomically(temporary, file)
        } catch (failure: Throwable) {
            try {
                Files.deleteIfExists(temporary)
            } catch (cleanup: Throwable) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    private fun readDisk(file: Path): ConfigSnapshot {
        val attributes = try {
            Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return ConfigSnapshot(0, emptyMap())
        }
        if (!attributes.isRegularFile || attributes.isSymbolicLink) {
            throw IOException("Plugin configuration must be a regular file: $file")
        }
        val bytes = Files.readAllBytes(file)
        val properties = Properties()
        try {
            // 解码器采用 REPORT，损坏的 UTF-8 不会被静默转换成替换字符。
            val text = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            properties.load(StringReader(text))
            if (properties.getProperty(FORMAT_KEY) != FORMAT) {
                throw IllegalArgumentException("Unknown plugin configuration format")
            }
            val revision = properties.getProperty(REVISION_KEY)
                ?.takeIf { it.matches(Regex("0|[1-9][0-9]*")) }
                ?.toLongOrNull()
                ?: throw IllegalArgumentException("Invalid plugin configuration revision")
            val values = linkedMapOf<String, String>()
            for (key in properties.stringPropertyNames().sorted()) {
                if (key.startsWith(VALUE_PREFIX)) values[key.removePrefix(VALUE_PREFIX)] = properties.getProperty(key)
            }
            return ConfigSnapshot(revision, values)
        } catch (invalid: IllegalArgumentException) {
            throw IOException("Invalid plugin configuration file: $file", invalid)
        }
    }

    private fun encode(snapshot: ConfigSnapshot): ByteArray {
        val properties = Properties()
        properties.setProperty(FORMAT_KEY, FORMAT)
        properties.setProperty(REVISION_KEY, snapshot.revision.toString())
        snapshot.values().forEach { (key, value) -> properties.setProperty(VALUE_PREFIX + key, value) }
        val writer = StringWriter()
        properties.store(writer, "Hearthstone strategy plugin configuration")
        return utf8(writer.toString())
    }

    private fun utf8(value: String): ByteArray {
        val encoded = UTF_8.newEncoder().encode(CharBuffer.wrap(value))
        return ByteArray(encoded.remaining()).also { encoded.get(it) }
    }

    private fun <T> withFileLock(operation: (Path) -> T): T {
        val file = canonicalTarget()
        val lock = FILE_LOCKS.computeIfAbsent(file) { Any() }
        return synchronized(lock) { operation(file) }
    }

    /**
     * 解析已有父目录，加载时不附带创建目录。
     */
    private fun canonicalTarget(): Path {
        var ancestor = requestedPath.parent
        while (ancestor != null) {
            try {
                return ancestor.toRealPath().resolve(ancestor.relativize(requestedPath)).normalize()
            } catch (_: NoSuchFileException) {
                ancestor = ancestor.parent
            }
        }
        throw IOException("No existing ancestor for plugin configuration: $requestedPath")
    }

    private fun <T> background(operation: () -> T): CompletionStage<T> {
        val result = CompletableFuture<T>()
        try {
            executor.execute {
                try {
                    result.complete(operation())
                } catch (failure: Throwable) {
                    result.completeExceptionally(failure)
                }
            }
        } catch (failure: Throwable) {
            result.completeExceptionally(failure)
        }
        return result.thenApply { it }
    }

    private companion object {
        val log = LoggerFactory.getLogger(PluginConfigurationStore::class.java)
        val pluginLog = MarkerFactory.getMarker("PLUGIN")
        const val FORMAT = "hs-plugin-config-v2"
        const val FORMAT_KEY = "metadata.format"
        const val REVISION_KEY = "metadata.revision"
        const val VALUE_PREFIX = "value."
        val FILE_LOCKS = ConcurrentHashMap<Path, Any>()
    }
}
