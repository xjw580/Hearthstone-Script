package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 策略会话使用的配置、规则和宿主服务。
 * @author 肖嘉威
 * @date 2026/10/25
 */
open class PluginContext private constructor(
    /**
     * 插件配置的只读视图。
     */
    val config: ConfigView,
    internal val ruleSource: ContextRules,
    /**
     * 当前插件可用的宿主服务。
     */
    val services: HostServices,
) {
    /**
     * 使用配置视图、已有规则和宿主服务创建会话上下文。
     */
    constructor(config: ConfigView, rules: RuleSet = RuleSet.empty(), services: HostServices = HostServices.none()) :
            this(config, ContextRules.Fixed(rules), services)

    /**
     * 首次读取规则或使用模拟时调用 [rules]，同一上下文复用其结果。
     */
    constructor(config: ConfigView, rules: () -> RuleSet, services: HostServices = HostServices.none()) :
            this(config, ContextRules.Deferred(rules), services)

    /**
     * 使用固定配置值、已有规则和宿主服务创建会话上下文。
     */
    constructor(
        values: Map<out String?, String?>?,
        rules: RuleSet = RuleSet.empty(),
        services: HostServices = HostServices.none()
    ) :
            this(ConfigView.fixed(SdkChecks.configSnapshot(values)), rules, services)

    /**
     * 当前插件使用的规则包，首次读取时准备规则。
     */
    val rules: RuleSet get() = ruleSource.value

    /**
     * 当前配置的不可变快照。
     */
    val configSnapshot: Map<String, String> get() = config.snapshot()

    /**
     * 创建使用指定规则包的上下文；配置视图与宿主服务保持不变。
     */
    fun withRules(rules: RuleSet): PluginContext = PluginContext(config, rules, services)

    /**
     * 创建按需获取规则的上下文，保留配置视图和宿主服务。
     */
    fun withRules(rules: () -> RuleSet): PluginContext = PluginContext(config, rules, services)

    /**
     * 创建使用指定宿主服务的上下文；配置视图与规则包保持不变。
     */
    fun withServices(hostServices: HostServices): PluginContext = PluginContext(config, ruleSource, hostServices)

    /**
     * 获取当前插件使用的宿主日志接口。
     */
    fun log(): PluginLog = services.log

    /**
     * 获取静态卡牌目录；目录资料不能用于补写未知的实时观测。
     */
    fun cards(): CardDefinitions = services.cards

    /**
     * 使用指定快照和当前插件规则打开模拟会话，返回成功、信息缺失或不支持结果。
     */
    fun simulation(snapshot: GameSnapshot, options: SimulationOptions = SimulationOptions()): SimulationOpenResult =
        services.simulation.open(snapshot, rules, options)

    /**
     * 读取当前配置的不可变快照。
     */
    fun configSnapshot(): Map<String, String> = configSnapshot

    /**
     * 获取绑定到当前插件的规则包。
     */
    fun rules(): RuleSet = rules

    /**
     * 获取当前插件可用的宿主服务。
     */
    fun services(): HostServices = services
    override fun equals(other: Any?): Boolean = other is PluginContext &&
            configSnapshot == other.configSnapshot && ruleSource == other.ruleSource && services == other.services

    override fun hashCode(): Int = java.util.Objects.hash(configSnapshot, ruleSource, services)
    override fun toString(): String =
        "PluginContext[configSnapshot=$configSnapshot, rules=$ruleSource, services=$services]"
}

internal sealed interface ContextRules {
    val value: RuleSet

    data class Fixed(override val value: RuleSet) : ContextRules {
        override fun toString() = value.toString()
    }

    class Deferred(load: () -> RuleSet) : ContextRules {
        private val rules = lazy(load)
        override val value: RuleSet by rules
        override fun toString() = rules.toString()
    }
}
