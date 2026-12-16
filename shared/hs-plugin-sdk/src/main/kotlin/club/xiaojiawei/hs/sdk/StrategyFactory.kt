package club.xiaojiawei.hs.sdk


/**
 * 创建独立持有的策略实例，不得共享可变会话状态。
 * 宿主可能在同一局内因暂停、身份变化或重建替换实例。
 * @author 肖嘉威
 * @date 2026/10/24
 */
interface StrategyFactory {
    /**
     * 在所属插件包内唯一且稳定的标识。
     */
    fun id(): StrategyId

    /**
     * 模式集合为空时不会意外启用自动匹配。
     */
    fun descriptor(): StrategyDescriptor = StrategyDescriptor(id(), id(), emptySet(), emptyList())

    /**
     * 创建一个独立策略实例；通过 context 读取配置、规则及宿主服务。
     * 每次调用应返回新实例。会话开始另行通知，关闭实例不表示游戏结束。
     */
    fun createSession(context: PluginContext): StrategySession
}
