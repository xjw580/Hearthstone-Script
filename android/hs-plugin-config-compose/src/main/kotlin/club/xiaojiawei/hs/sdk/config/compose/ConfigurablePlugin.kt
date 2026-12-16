package club.xiaojiawei.hs.sdk.config.compose

import club.xiaojiawei.hs.sdk.config.PluginConfig

/**
 * 为安卓策略插件提供可选的 Compose 设置页。
 * @author 肖嘉威
 * @date 2026/11/26 12:44
 */
interface ConfigurablePlugin {
    /**
     * 在主线程创建设置页。每次打开页面时宿主传入一个新的配置编辑副本。
     */
    fun createSettingsPage(config: PluginConfig): PluginConfigPage
}
