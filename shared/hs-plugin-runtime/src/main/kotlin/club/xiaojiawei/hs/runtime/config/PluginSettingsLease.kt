package club.xiaojiawei.hs.runtime.config

import club.xiaojiawei.hs.sdk.StrategyPlugin
import club.xiaojiawei.hs.sdk.config.PluginConfig

/**
 * 在设置页及其已提交的配置保存结束后释放插件。
 * @author 肖嘉威
 * @date 2026/12/2 01:45
 */
class PluginSettingsLease(private val releasePlugin: () -> Unit) {
    private var users = 1
    private var closed = false

    fun editor(store: PluginConfigurationStore, pluginId: String, plugin: StrategyPlugin) =
        PluginConfig(store.view.snapshot()) { values ->
            synchronized(this) {
                check(!closed) { "设置页已关闭" }
                users++
            }
            try {
                store.saveAndNotify(pluginId, values) { plugin.onConfigChanged(store.view) }
                    .whenComplete { _, _ -> release() }
            } catch (error: Throwable) {
                release()
                throw error
            }
        }

    fun close(closePage: () -> Unit = {}) {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        try {
            closePage()
        } finally {
            release()
        }
    }

    private fun release() {
        val finished = synchronized(this) { --users == 0 }
        if (finished) releasePlugin()
    }
}
