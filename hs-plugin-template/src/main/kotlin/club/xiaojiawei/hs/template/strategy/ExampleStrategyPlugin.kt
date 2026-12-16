package club.xiaojiawei.hs.template.strategy

import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.sdk.config.ConfigurablePlugin
import club.xiaojiawei.hs.sdk.config.PluginConfig
import club.xiaojiawei.hs.sdk.config.PluginConfigPage
import java.time.Clock

/**
 * 唯一的 SPI 提供者，公开无参数构造函数不执行游戏或界面工作。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ExampleStrategyPlugin internal constructor(private val clock: Clock) : StrategyPlugin, ConfigurablePlugin {
    constructor() : this(Clock.systemUTC())

    private var initialized = false
    private var closed = false
    override fun definition() = plugin("example.strategy", "策略开发示例", "1.0.0") {
        author = "肖嘉威"
        description = "演示策略和卡牌规则的实现。"
        strategy("example", "策略开发示例") {
            session { context ->
                ensureOpen()
                ExampleConfiguration.parse(context.configSnapshot)
                ExampleStrategySession(clock)
            }
            modes = setOf(RunModeEnum.STANDARD)
        }
    }


    override fun initialize(config: ConfigView, log: PluginLog) {
        check(!closed && !initialized) { "Plugin cannot be initialized again" }
        ExampleConfiguration.parse(config.snapshot())
        initialized = true
    }

    override fun rules() = ExampleCardRules.RULES
    override fun onConfigChanged(config: ConfigView) {
        ensureOpen()
        ExampleConfiguration.parse(config.snapshot())
    }


    override fun createSettingsPage(config: PluginConfig): PluginConfigPage {
        ensureOpen()
        return ExampleSettingsPage(config)
    }

    private fun ensureOpen() {
        check(initialized && !closed) { "Plugin is not active" }
    }

    override fun close() {
        closed = true
    }
}
