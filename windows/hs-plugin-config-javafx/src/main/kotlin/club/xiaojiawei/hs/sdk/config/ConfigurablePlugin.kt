package club.xiaojiawei.hs.sdk.config

/**
 * 提供插件配置页面的接口。
 * @author 肖嘉威
 * @date 2026/10/24
 */
interface ConfigurablePlugin {
    fun createSettingsPage(config: PluginConfig): PluginConfigPage
}
