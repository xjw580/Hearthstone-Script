package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.sdk.cards.RuleSet


/**
 * 单个插件包的 ServiceLoader 入口，可提供多个策略及可选规则。
 * 构造函数不启动对局工作；宿主先停止会话，再关闭插件。
 * 可选自定义界面位于独立模块。
 * @author 肖嘉威
 * @date 2026/10/24
 */
interface StrategyPlugin : AutoCloseable {
    /**
     * 声明插件信息和固定策略列表。宿主在发现插件时构建一次声明，此时尚未初始化插件。
     */
    fun definition(): PluginDefinitionBuilder

    /**
     * 返回插件提供的卡牌模拟规则；不提供规则时返回空规则包。
     * 宿主在首次使用规则时获取一次，与宿主基础规则合并并绑定到当前插件包；相同卡号以本插件定义为准。
     */
    fun rules(): RuleSet = RuleSet.empty()

    /**
     * 首次打开设置页或运行策略时初始化插件级资源。通过 [config] 读取配置，通过 [log] 写入日志。
     */
    fun initialize(config: ConfigView, log: PluginLog) {}

    /**
     * 宿主成功保存配置后调用，通过 [config] 读取已保存的值。
     */
    fun onConfigChanged(config: ConfigView) {}

    /**
     * 释放插件级资源；宿主先停止策略会话，再调用本方法。
     */
    override fun close() {}
}
