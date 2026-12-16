package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.sdk.cards.SimulationService

/**
 * 策略会话可用的宿主服务，实现须支持并发读取。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class HostServices(
    /**
     * 插件日志接口。
     */
    val log: PluginLog,
    /**
     * 静态卡牌目录；可用性由目录的 availability 表示。
     */
    val cards: CardDefinitions,
    /**
     * 模拟服务；宿主未接入时返回不支持结果。
     */
    val simulation: SimulationService = MissingSimulationService,
    /**
     * 法术效果分类服务。
     */
    val spells: SpellClassification = SpellClassification.UNAVAILABLE,
    /**
     * 判断酒馆英雄技能是否直接为一个指定随从增加攻防。无法识别时返回 false。
     */
    val isTargetedHeroPowerStatBuff: (CardDefinition) -> Boolean,
) {
    /**
     * 创建提供日志、卡库和可选模拟及法术分类的宿主服务。
     */
    constructor(
        log: PluginLog, cards: CardDefinitions, simulation: SimulationService = MissingSimulationService,
        spells: SpellClassification = SpellClassification.UNAVAILABLE,
    ) : this(log, cards, simulation, spells, NO_HERO_POWER_BUFF)

    companion object {
        private val NO_HERO_POWER_BUFF: (CardDefinition) -> Boolean = { false }
        private val NONE = HostServices(
            PluginLog.noop(),
            CardDefinitions.unavailable("宿主未提供静态卡牌目录")
        )

        /**
         * 返回不提供卡库与模拟能力、丢弃日志的服务集合，适用于独立构造上下文。
         */
        fun none(): HostServices = NONE
    }

    /**
     * 获取插件日志接口。
     */
    fun log(): PluginLog = log

    /**
     * 获取静态卡牌目录；先检查 availability 判断宿主是否提供了目录。
     */
    fun cards(): CardDefinitions = cards

    /**
     * 获取模拟服务；未接入服务时查询会得到不支持结果。
     */
    fun simulation(): SimulationService = simulation
    override fun equals(other: Any?): Boolean = other is HostServices &&
            log == other.log && cards == other.cards && simulation == other.simulation && spells == other.spells &&
            isTargetedHeroPowerStatBuff == other.isTargetedHeroPowerStatBuff

    override fun hashCode(): Int = java.util.Objects.hash(log, cards, simulation, spells, isTargetedHeroPowerStatBuff)
    override fun toString(): String = "HostServices[log=$log, cards=$cards, simulation=$simulation, spells=$spells]"
}
