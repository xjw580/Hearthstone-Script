package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.sdk.cards.RuleSet
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.Collections
import java.util.Locale

/**
 * 已加载插件的所有权句柄，宿主须在关闭插件前等待其全部策略会话停止。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class LoadedStrategyPlugin internal constructor(
    private val descriptor: PluginDescriptor,
    private val plugin: StrategyPlugin,
    factories: List<StrategyFactory>,
    private val contexts: PluginContextFactory,
    private var enabled: Boolean,
    private val packagePath: Path?,
    private val ownedLoader: URLClassLoader?,
) : AutoCloseable {
    private val strategies: Map<String, StrategyFactory>
    private val strategyDescriptors: Map<String, StrategyDescriptor>
    private val declaredRules by lazy { plugin.rules() }
    private var initialization: Result<Unit>? = null
    private var closed = false

    init {
        val descriptors = linkedMapOf<String, StrategyDescriptor>()
        val registered = linkedMapOf<String, StrategyFactory>()
        val ids = mutableSetOf<String>()
        for (factory in factories) {
            val id = factory.id()
            PluginCatalog.validateId(id, "Strategy factory")
            require(ids.add(id.lowercase(Locale.ROOT))) { "Duplicate strategy factory id: $id" }
            val descriptor = factory.descriptor()
            require(id == descriptor.id) { "Strategy descriptor id differs from factory id: $id" }
            descriptors[id] = descriptor
            registered[id] = object : StrategyFactory {
                override fun id() = id
                override fun descriptor() = descriptor
                override fun createSession(context: PluginContext): StrategySession =
                    factory.createSession(sessionContext(context))
            }
        }
        strategyDescriptors = Collections.unmodifiableMap(descriptors)
        strategies = Collections.unmodifiableMap(registered)
    }

    fun descriptor() = descriptor
    fun packagePath() = packagePath
    @Synchronized fun isClosed() = closed
    @Synchronized fun isEnabled() = enabled
    @Synchronized fun setEnabled(enabled: Boolean) { requireOpen(); this.enabled = enabled }
    fun rules(): RuleSet = context().rules
    @Synchronized fun plugin(): StrategyPlugin { requireOpen(); return plugin }
    @Synchronized fun strategies(): Map<String, StrategyFactory> { requireOpen(); return strategies }
    @Synchronized fun strategyDescriptors(): Map<String, StrategyDescriptor> { requireOpen(); return strategyDescriptors }

    @Synchronized
    fun initialize(): StrategyPlugin {
        requireEnabled()
        initialize { contexts.create(descriptor, packagePath) }
        return plugin
    }

    fun context(): PluginContext = sessionContext(null)

    @Synchronized
    private fun sessionContext(configuration: PluginContext?): PluginContext {
        requireEnabled()
        if (configuration is SessionContext && configuration.owner === this) return configuration
        val host = contexts.create(descriptor, packagePath)
        initialize { host }
        return SessionContext(this, configuration?.config ?: host.config, host)
    }

    private fun initialize(context: () -> PluginContext) {
        val result = initialization ?: runCatching {
            val host = context()
            try {
                plugin.initialize(host.config, host.log())
            } catch (error: Error) {
                if (error !is LinkageError && error !is AssertionError) throw error
                val reason = error.message ?: error.javaClass.simpleName
                throw IllegalStateException("插件 ${descriptor.name} 初始化失败：$reason", error)
            }
        }.also { initialization = it }
        result.getOrThrow()
    }

    private class SessionContext(val owner: LoadedStrategyPlugin, config: ConfigView, host: PluginContext) :
        PluginContext(config, { owner.declaredRules.withFallback(host.rules) }, host.services)

    private fun requireEnabled() {
        requireOpen()
        check(enabled) { "插件已停用：${descriptor.id}" }
    }

    private fun requireOpen() { check(!closed) { "Plugin is closed: ${descriptor.id}" } }

    override fun close() {
        synchronized(this) { if (closed) return; closed = true }
        var failure: Throwable? = null
        try { plugin.close() } catch (error: Throwable) { failure = error }
        finally {
            try { ownedLoader?.close() } catch (error: Throwable) {
                if (failure == null) failure = error else if (failure !== error) failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}
