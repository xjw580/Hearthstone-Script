package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.builtin.BuiltinStrategyPlugin
import club.xiaojiawei.hs.generator.CardRuleGenerator
import club.xiaojiawei.hs.app.catalog.CardCatalog
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.runtime.loader.PluginCatalog
import club.xiaojiawei.hs.sdk.PluginContext
import club.xiaojiawei.hs.sdk.config.*
import club.xiaojiawei.hs.runtime.config.PluginConfigurationStore
import club.xiaojiawei.hs.runtime.config.PluginSettingsLease
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 独立持有插件实例及配置，不依附于设置窗口或对局会话。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginHost private constructor(
    val catalog: PluginCatalog,
    private val stores: Map<String, PluginConfigurationStore>,
    private val callbacks: ExecutorService,
    private val storage: ExecutorService,
    private val services: DesktopPluginServices,
) {
    private var leases = 0
    private var closing: CompletableFuture<Void>? = null
    private val released = CompletableFuture<Void>()

    @Volatile
    var stopGames: () -> CompletionStage<Void> = { CompletableFuture.completedFuture(null) }

    @Synchronized
    fun openManagement(ownsHost: Boolean = false): PluginManagementSession {
        check(closing == null) { "插件宿主正在关闭" }
        leases++
        return PluginManagementSession(this, ownsHost)
    }

    @Synchronized
    internal fun releaseLease() {
        check(leases > 0)
        leases--
        if (leases == 0 && closing != null) released.complete(null)
    }

    internal fun hasEditor(pluginId: String): Boolean {
        val loaded = catalog.plugins()[pluginId] ?: return false
        val provider = loaded.plugin()
        return loaded.isEnabled() && (provider is BuiltinStrategyPlugin || provider is ConfigurablePlugin)
    }

    @Synchronized
    internal fun createEditor(pluginId: String): CompletionStage<PluginConfigPage> {
        check(closing == null) { "插件宿主正在关闭" }
        val loaded = requireNotNull(catalog.plugins()[pluginId]) { "插件未加载: $pluginId" }
        val initialized = CompletableFuture.supplyAsync(loaded::initialize, callbacks)
        leases++
        val lease = PluginSettingsLease(::releaseLease)
        return initialized.thenApplyAsync<PluginConfigPage>({ provider ->
            val store = requireNotNull(stores[pluginId])
            val editor = lease.editor(store, pluginId, provider)
            val page = when (provider) {
                is BuiltinStrategyPlugin -> provider.createSettingsPage(
                    editor, services.forPlugin(pluginId).cards, loaded.strategyDescriptors().values,
                )

                is ConfigurablePlugin -> provider.createSettingsPage(editor)
                else -> error("插件未提供设置页：$pluginId")
            }
            object : PluginConfigPage by page {
                override fun close() = lease.close(page::close)
            }
        }, { task -> runUI { task.run() } }).whenComplete { _, failure ->
            if (failure != null) lease.close()
        }.minimalCompletionStage()
    }

    fun closeAsync(): CompletionStage<Void> {
        val result: CompletableFuture<Void>
        synchronized(this) {
            closing?.let { return it.minimalCompletionStage() }
            result = CompletableFuture()
            closing = result
            if (leases == 0) released.complete(null)
        }
        try {
            stopGames().thenCompose { released }.whenComplete { _, stopFailure ->
                if (stopFailure != null) {
                    // 对局会话清理失败时，不能卸载其所属插件。
                    result.completeExceptionally(stopFailure)
                } else try {
                    callbacks.execute {
                        try {
                            catalog.close()
                            result.complete(null)
                        } catch (failure: Throwable) {
                            result.completeExceptionally(failure)
                        } finally {
                            storage.shutdown()
                            callbacks.shutdown()
                        }
                    }
                } catch (failure: Throwable) {
                    result.completeExceptionally(failure)
                }
            }
        } catch (failure: Throwable) {
            result.completeExceptionally(failure)
        }
        return result.minimalCompletionStage()
    }

    companion object {
        fun openAsync(
            packagesRoot: Path, configurationRoot: Path,
            hostLoader: ClassLoader = PluginHost::class.java.classLoader,
            disabledIds: Set<String> = emptySet(),
            cardCatalog: () -> CardCatalog = CardCatalog.Companion::default,
        ): CompletionStage<PluginHost> {
            val callbacks = executor("plugin-host")
            val storage = executor("plugin-configuration")
            val result = CompletableFuture<PluginHost>()
            callbacks.execute {
                try {
                    val stores = ConcurrentHashMap<String, PluginConfigurationStore>()
                    val cards by lazy(cardCatalog)
                    val services = DesktopPluginServices({ cards })
                    val generatedRules by lazy { CardRuleGenerator().lazyRules(cards.path) }
                    val root = configurationRoot.toAbsolutePath().normalize()
                    val catalog =
                        PluginCatalog.load(packagesRoot, hostLoader, true, disabledIds) { descriptor, packagePath ->
                            val store = stores.computeIfAbsent(descriptor.id) { id ->
                                val directory = packagePath ?: root
                                val path = directory.resolve("plugin-${id.lowercase(Locale.ROOT)}.properties")
                                PluginConfigurationStore(path, storage).also { it.load().toCompletableFuture().join() }
                            }
                            PluginContext(
                                store.view,
                                rules = { generatedRules },
                                services = services.forPlugin(descriptor.id)
                            )
                        }
                    catalog.failedPlugins().forEach { failure ->
                        PluginCatalog.logLoadFailure(failure.descriptor?.id ?: failure.source, failure.error)
                    }
                    result.complete(PluginHost(catalog, stores, callbacks, storage, services))
                } catch (failure: Throwable) {
                    storage.shutdown()
                    callbacks.shutdown()
                    result.completeExceptionally(failure)
                }
            }
            return result.minimalCompletionStage()
        }

        private fun executor(name: String): ExecutorService =
            Executors.newSingleThreadExecutor { task -> Thread(task, name).apply { isDaemon = true } }
    }
}
