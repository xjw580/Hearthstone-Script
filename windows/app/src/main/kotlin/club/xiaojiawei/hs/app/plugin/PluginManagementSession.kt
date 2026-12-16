package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.sdk.config.PluginConfigPage
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/**
 * 插件设置页面的管理会话与生命周期租约。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginManagementSession internal constructor(private val host: PluginHost, private val ownsHost: Boolean) {
    val catalog get() = host.catalog
    private var closing: CompletionStage<Void>? = null

    fun hasEditor(pluginId: String): Boolean = host.hasEditor(pluginId)

    @Synchronized
    fun createEditor(pluginId: String): CompletionStage<PluginConfigPage> {
        check(closing == null) { "插件管理会话已关闭" }
        return host.createEditor(pluginId)
    }

    /**
     * 释放页面持有的管理会话。
     */
    @Synchronized
    fun closeAsync(): CompletionStage<Void> {
        closing?.let { return it }
        host.releaseLease()
        return (if (ownsHost) host.closeAsync() else CompletableFuture.completedFuture<Void>(null)
            .minimalCompletionStage())
            .also { closing = it }
    }

    companion object {
        /**
         * 工具和测试可以独立持有宿主，桌面页面则借用应用的长期宿主。
         */
        fun openAsync(
            packagesRoot: Path, configurationRoot: Path,
            hostLoader: ClassLoader = PluginManagementSession::class.java.classLoader
        ): CompletionStage<PluginManagementSession> =
            PluginHost.openAsync(packagesRoot, configurationRoot, hostLoader).thenApply { it.openManagement(true) }
    }
}
