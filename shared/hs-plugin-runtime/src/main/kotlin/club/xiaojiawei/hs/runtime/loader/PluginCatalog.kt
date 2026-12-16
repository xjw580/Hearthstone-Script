package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.*
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.io.IOException
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import java.util.Collections
import java.util.Locale
import java.util.ServiceLoader

/**
 * 发现策略插件并登记其固定策略清单，关闭前宿主须先停止全部会话。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginCatalog private constructor() : AutoCloseable {
    private val plugins = linkedMapOf<String, LoadedStrategyPlugin>()
    private val failures = mutableListOf<PluginLoadFailure>()
    private var closed = false

    @Synchronized fun plugins(): Map<String, LoadedStrategyPlugin> = Collections.unmodifiableMap(LinkedHashMap(plugins))
    @Synchronized fun disabledPlugins(): List<PluginDescriptor> =
        plugins.values.filterNot { it.isEnabled() }.map { it.descriptor() }
    @Synchronized fun failedPlugins(): List<PluginLoadFailure> = java.util.List.copyOf(failures)
    @Synchronized fun isClosed() = closed

    private fun discoverPackages(root: Path, hostLoader: ClassLoader, candidates: MutableCollection<Candidate>) {
        PluginPackageLayout.directories(root).forEach { discoverPackage(it, hostLoader, candidates) }
    }

    private fun discoverPackage(directory: Path, hostLoader: ClassLoader, candidates: MutableCollection<Candidate>) {
        var loader: PackageClassLoader? = null
        var plugin: StrategyPlugin? = null
        var descriptor: PluginDescriptor? = null
        var requiredApi: ApiVersion? = null
        try {
            val urls = packageUrls(directory)
            val metadata = PluginApiManifest.read(PluginPackageLayout.archive(directory))
            requiredApi = metadata.requiredApi
            metadata.requireSupportedBy(ApiVersion.CURRENT)
            loader = PackageClassLoader(urls, hostLoader)
            val providers = ServiceLoader.load(StrategyPlugin::class.java, loader).stream().toList()
            require(providers.size == 1) { "A package must declare exactly one StrategyPlugin provider" }
            val provider = providers.single()
            val providerClass = provider.type().name
            require(provider.type().classLoader === loader) { "Package provider resolved to a parent class: $providerClass" }
            plugin = provider.get()
            val definition = plugin.definition()
            descriptor = definition.descriptor()
            metadata.requireMatches(descriptor)
            validateDescriptor(descriptor)
            candidates.add(Candidate(directory, plugin, descriptor, definition, loader))
        } catch (error: Throwable) {
            cleanup(plugin, loader, error)
            failures.add(PluginLoadFailure(directory.toString(), directory, descriptor, error, requiredApi))
        }
    }

    private fun discoverBuiltIns(hostLoader: ClassLoader, candidates: MutableCollection<Candidate>) {
        val providers = ServiceLoader.load(StrategyPlugin::class.java, hostLoader).stream().iterator()
        while (true) {
            var plugin: StrategyPlugin? = null
            var descriptor: PluginDescriptor? = null
            var source = "内置插件"
            try {
                if (!providers.hasNext()) return
                val provider = providers.next()
                source = provider.type().name
                plugin = provider.get()
                val definition = plugin.definition()
                descriptor = definition.descriptor()
                validateDescriptor(descriptor)
                candidates.add(Candidate(null, plugin, descriptor, definition, null))
            } catch (error: Throwable) {
                cleanup(plugin, null, error)
                failures.add(PluginLoadFailure(source, null, descriptor, error))
            }
        }
    }

    private fun register(candidate: Candidate, contexts: PluginContextFactory, enabled: Boolean) {
        try {
            plugins[candidate.descriptor.id] = LoadedStrategyPlugin(
                candidate.descriptor, candidate.plugin, candidate.definition.build().strategies,
                contexts, enabled, candidate.path, candidate.loader,
            )
        } catch (error: Throwable) {
            cleanup(candidate.plugin, candidate.loader, error)
            failures.add(PluginLoadFailure(candidate.path?.toString() ?: candidate.plugin.javaClass.name,
                candidate.path, candidate.descriptor, error))
        }
    }

    override fun close() {
        closePlugins().forEach { log.info(pluginLog, "插件已卸载: {}", it.descriptor().id) }
    }

    private fun closePlugins(): List<LoadedStrategyPlugin> {
        val handles = synchronized(this) {
            if (closed) return emptyList()
            closed = true
            plugins.values.toList()
        }
        var failure: Throwable? = null
        for (handle in handles.asReversed()) try { handle.close() }
        catch (error: Throwable) { failure = combine(failure, error) }
        failure?.let { throw it }
        return handles
    }

    private data class Candidate(val path: Path?, val plugin: StrategyPlugin,
                                 val descriptor: PluginDescriptor, val definition: PluginDefinitionBuilder, val loader: URLClassLoader?)

    companion object {
        const val RUNNING_PLUGIN_DISABLE_MESSAGE = "该插件的策略正在运行，不能禁用"
        private val log = LoggerFactory.getLogger(PluginCatalog::class.java)
        private val pluginLog = MarkerFactory.getMarker("PLUGIN")
        private val SAFE_ID = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")

        fun logLoadFailure(source: String, failure: Throwable) {
            log.warn(pluginLog, "插件加载失败: $source", failure)
        }

        fun canSetEnabled(
            pluginId: String, enabled: Boolean, selectedPluginId: String?, strategyHasInput: () -> Boolean,
        ): Boolean = enabled || pluginId != selectedPluginId || !strategyHasInput()

        fun load(packagesRoot: Path, hostLoader: ClassLoader, includeBuiltIns: Boolean,
                 disabledIds: Set<String>, contexts: PluginContextFactory): PluginCatalog =
            load(disabledIds, contexts) { catalog, candidates ->
                if (includeBuiltIns) catalog.discoverBuiltIns(hostLoader, candidates)
                catalog.discoverPackages(packagesRoot.toAbsolutePath().normalize(), hostLoader, candidates)
            }

        /**
         * 登记由平台加载器提供的插件。禁用的插件也保留描述信息和策略清单。
         */
        fun loadProviders(providers: Iterable<PluginProvider>, disabledIds: Set<String>,
                          contexts: PluginContextFactory): PluginCatalog =
            load(disabledIds, contexts) { catalog, candidates ->
                for (provider in providers) {
                    var plugin: StrategyPlugin? = null
                    var descriptor: PluginDescriptor? = null
                    try {
                        provider.manifest?.requireSupportedBy(ApiVersion.CURRENT)
                        plugin = provider.create()
                        val definition = plugin.definition()
                        descriptor = definition.descriptor()
                        provider.manifest?.requireMatches(descriptor)
                        validateDescriptor(descriptor)
                        candidates.add(Candidate(provider.packagePath, plugin, descriptor, definition, null))
                    } catch (error: Throwable) {
                        cleanup(plugin, null, error)
                        catalog.failures.add(PluginLoadFailure(provider.source, provider.packagePath, descriptor,
                            error, provider.manifest?.requiredApi ?: descriptor?.requiredApi()))
                    }
                }
            }

        private fun load(disabledIds: Set<String>, contexts: PluginContextFactory,
                         discover: (PluginCatalog, MutableCollection<Candidate>) -> Unit): PluginCatalog {
            val disabledKeys = disabledIds.mapTo(mutableSetOf(), ::key)
            val catalog = PluginCatalog()
            val candidates = ArrayDeque<Candidate>()
            try {
                discover(catalog, candidates)
                val duplicateIds = candidates.groupingBy { key(it.descriptor.id) }.eachCount()
                    .filterValues { it > 1 }.keys
                while (candidates.isNotEmpty()) {
                    val candidate = candidates.removeFirst()
                    if (key(candidate.descriptor.id) in duplicateIds) {
                        val error = IllegalArgumentException("Duplicate plugin id: ${candidate.descriptor.id}")
                        cleanup(candidate.plugin, candidate.loader, error)
                        catalog.failures.add(PluginLoadFailure(candidate.path?.toString() ?: candidate.plugin.javaClass.name,
                            candidate.path, candidate.descriptor, error))
                    } else catalog.register(candidate, contexts, key(candidate.descriptor.id) !in disabledKeys)
                }
                catalog.plugins.keys.forEach { log.info(pluginLog, "插件已加载: {}", it) }
                return catalog
            } catch (error: Throwable) {
                candidates.descendingIterator().forEachRemaining { cleanup(it.plugin, it.loader, error) }
                try { catalog.closePlugins() } catch (closing: Throwable) { combine(error, closing) }
                throw error
            }
        }

        private fun packageUrls(directory: Path): Array<URL> {
            val pluginJar = PluginPackageLayout.archive(directory)
            if (!Files.isRegularFile(pluginJar)) throw IOException("Missing plugin.jar in $directory")
            val urls = mutableListOf(pluginJar.toUri().toURL())
            val libraries = directory.resolve("lib")
            if (Files.exists(libraries)) Files.list(libraries).use { entries ->
                entries.filter(Files::isRegularFile).filter { it.fileName.toString().lowercase(Locale.ROOT).endsWith(".jar") }
                    .sorted().forEachOrdered { urls.add(it.toUri().toURL()) }
            }
            return urls.toTypedArray()
        }
        private fun validateDescriptor(descriptor: PluginDescriptor) {
            require(ApiVersion.CURRENT.supports(descriptor.requiredApi())) { "Plugin requires SDK ${descriptor.requiredApi()}; host provides SDK ${ApiVersion.CURRENT}" }
            validateId(descriptor.id, "Plugin")
        }
        internal fun validateId(id: String, kind: String) {
            require(SAFE_ID.matches(id)) { "$kind id must match [a-zA-Z0-9][a-zA-Z0-9._-]* and contain at most 128 characters" }
        }
        private fun cleanup(plugin: StrategyPlugin?, loader: URLClassLoader?, primary: Throwable?): Throwable? {
            var failure = primary
            try { plugin?.close() } catch (error: Throwable) { failure = combine(failure, error) }
            try { loader?.close() } catch (error: Throwable) { failure = combine(failure, error) }
            return failure
        }
        private fun combine(primary: Throwable?, extra: Throwable): Throwable = primary?.also { if (it !== extra) it.addSuppressed(extra) } ?: extra
        private fun key(id: String) = id.lowercase(Locale.ROOT)
    }
}

/**
 * 无法使用的插件及其加载错误；描述信息可能在加载失败前尚未取得。
 */
data class PluginLoadFailure(
    val source: String,
    val packagePath: Path?,
    val descriptor: PluginDescriptor?,
    val error: Throwable,
    val requiredApi: ApiVersion? = descriptor?.requiredApi(),
)
