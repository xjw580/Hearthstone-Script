package club.xiaojiawei.hs.builtin

import club.xiaojiawei.hs.builtin.settings.BuiltinSettingsPage
import club.xiaojiawei.hs.sdk.CardDefinitions
import club.xiaojiawei.hs.sdk.StrategyDescriptor
import club.xiaojiawei.hs.sdk.config.PluginConfig
import club.xiaojiawei.hs.sdk.config.PluginConfigPage

/**
 * 为桌面内置策略提供配置页面。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class BuiltinStrategyPlugin : BuiltinStrategy() {

    fun createSettingsPage(
        config: PluginConfig, cards: CardDefinitions, strategies: Collection<StrategyDescriptor>,
    ): PluginConfigPage = BuiltinSettingsPage(
        config, cards, strategies.map { it.id to it.displayName }
    )
}
