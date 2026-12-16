package club.xiaojiawei.hs.sdk

/**
 * 插件声明 DSL
 * @author 肖嘉威
 * @date 2026/11/5 11:49
 */
@DslMarker
annotation class PluginDsl

/**
 * 插件声明结果
 */
class PluginDefinition internal constructor(
    /**
     * 插件描述信息。
     */
    val descriptor: PluginDescriptor,
    /**
     * 按声明顺序收集的策略工厂。
     */
    val strategies: List<StrategyFactory>,
)

/**
 * 插件信息及策略声明
 */
@PluginDsl
class PluginDefinitionBuilder(
    private val id: PluginId,
    private val name: String,
    private val version: String,
) {
    /**
     * 插件要求的 SDK 契约主版本。
     */
    var apiMajor: Int = PluginDescriptor.CURRENT_API_MAJOR
    /**
     * 插件要求的最低 SDK 契约修订号。
     */
    var minimumApiRevision: Int = ApiVersion.BASELINE_API_REVISION
    /**
     * 插件作者的展示名称。
     */
    var author: String = ""
    /**
     * 插件用途的展示说明。
     */
    var description: String = ""
    private val strategyProviders = mutableListOf<() -> List<StrategyFactory>>()

    /**
     * 注册已有策略工厂，保留声明顺序；不会在这里创建会话。
     */
    fun strategy(factory: StrategyFactory) {
        strategyProviders += { listOf(factory) }
    }

    /**
     * 声明固定策略列表。宿主在发现插件时调用提供者，此时插件尚未初始化。
     */
    fun strategies(provider: () -> List<StrategyFactory>) {
        strategyProviders += provider
    }

    /**
     * 声明一个策略；configure 中必须且只能调用一次 session 注册会话工厂。
     * @param id 插件内唯一且稳定的策略标识。
     * @param name 展示给用户的策略名称。
     */
    fun strategy(
        id: StrategyId,
        name: String,
        configure: StrategyDefinitionBuilder.() -> Unit,
    ) {
        val builder = StrategyDefinitionBuilder(id, name).apply(configure)
        val descriptor = builder.build()
        val createSession = checkNotNull(builder.sessionFactory) { "策略必须声明 session" }
        strategy(object : StrategyFactory {
            override fun id(): StrategyId = descriptor.id
            override fun descriptor(): StrategyDescriptor = descriptor
            override fun createSession(context: PluginContext): StrategySession = createSession(context)
        })
    }

    /**
     * 根据当前字段创建插件描述，不调用策略列表提供者。
     */
    fun descriptor() = PluginDescriptor(id, name, version, apiMajor, minimumApiRevision, author, description)

    /**
     * 生成插件描述并按声明顺序收集策略。宿主在发现插件时构建一次。
     */
    fun build() = PluginDefinition(
        descriptor(),
        strategyProviders.flatMap { it() },
    )
}

/**
 * 策略信息声明
 */
@PluginDsl
class StrategyDefinitionBuilder internal constructor(
    private val id: StrategyId,
    private val name: String,
) {
    /**
     * 供用户了解策略用途的说明。
     */
    var description: String = ""

    /**
     * 允许自动匹配的模式；空集合表示不启用自动大厅导航。
     */
    var modes: Set<RunModeEnum> = emptySet()
    private val decks = mutableListOf<DeckPreset>()
    internal var sessionFactory: ((PluginContext) -> StrategySession)? = null
        private set

    /**
     * 声明会话创建函数，每个策略必须声明一次。
     * 宿主调用 factory 时应返回独立的策略实例，不共享可变会话状态。
     */
    fun session(factory: (PluginContext) -> StrategySession) {
        check(sessionFactory == null) { "策略只能声明一次 session" }
        sessionFactory = factory
    }

    /**
     * 追加一个推荐卡组；name 为展示名称，code 为炉石卡组代码。
     */
    fun deck(name: String, code: String) {
        decks += DeckPreset(name, code)
    }

    internal fun build() = StrategyDescriptor(id, name, modes, decks, description)
}

/**
 * 创建插件声明构建器并立即执行 configure；此时不会创建策略会话。
 * @param id 稳定的插件标识。
 * @param name 插件展示名称。
 * @param version 插件自身发布版本，与 SDK 契约版本独立。
 */
fun plugin(
    id: PluginId,
    name: String,
    version: String,
    configure: PluginDefinitionBuilder.() -> Unit,
): PluginDefinitionBuilder = PluginDefinitionBuilder(id, name, version).apply(configure)
