package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.CardRaceEnum

/**
 * 能力的注册定义。具体运行记忆属于 AbilityInstance。
 * @author 肖嘉威
 * @date 2026/10/25
 */
enum class AbilityKindEnum {
    PLAY, ACTIVATED, BATTLECRY, DEATHRATTLE, TRIGGER, AURA, REPLACEMENT,

    /**
     * 打出此牌前，其控制者在本回合已打出过其他牌时生效。
     */
    COMBO,

    /**
     * 从控制者手牌的最左端或最右端打出此牌时生效。判定使用出牌前的位置。
     */
    OUTCAST,

    /**
     * 从手牌打出此牌恰好用尽可用法力值时生效。判定包含临时法力值和牌的当前费用。
     */
    FINALE,

    /**
     * 连击未激活时执行的出牌效果。与 COMBO 配合声明被连击替换的基础效果。
     */
    WITHOUT_COMBO
}

/**
 * CARD_PLAYED 在出牌效果前派发；CARD_RESOLVED 在出牌效果及其触发、死亡结算完成后派发。
 * CARD_RESOLVED 的触发资格在出牌开始时确定，来源必须保持激活至后置触发阶段。
 * 此事件的 lastKnown 保留打出前的手牌实体，可用于读取打出时的属性。
 * HERO_POWER_RESOLVED 在英雄技能效果完成后派发，source 为技能，target 为使用者的玩家实体（快照包含时）。
 * 只有使用技能前已激活且结算后仍在原区域、由原玩家控制的能力可以响应。
 */
enum class EventKindEnum {
    CARD_PLAYED, CARD_RESOLVED, SUMMONED, DAMAGED, HEALED, DIED, TURN_STARTED, TURN_ENDED, ATTACKED, ABILITY_TRIGGERED,
    DRAWN, CARD_BURNED, ARMOR_GAINED, CONTROLLER_CHANGED, TRANSFORMED, HERO_POWER_RESOLVED,

    /**
     * 攻击者向防守者发起普通或强制攻击时触发。source 为攻击者，target 为防守者。
     * 该事件的响应在战斗伤害之前结算。攻击取消时仍已声明，但不会产生 ATTACKED 事件。
     */
    ATTACK_DECLARED,

    /**
     * 角色受到超过其缺失生命值的治疗时派发。target 是受治疗的角色，amount 是溢出的治疗量。
     * 角色已经满血时仍可触发。实际恢复的生命值由 HEALED 事件报告。
     */
    OVERHEALED,

    /**
     * 奥秘满足条件并揭示时触发。source 和 target 均为该奥秘，lastKnown 保留揭示前的状态。
     */
    SECRET_REVEALED,

    /**
     * 招募阶段出售随从后触发。source 是卖出随从的玩家实体，target 是已离场的随从。
     * lastKnown 保留该随从出售前的场上状态，出售前处于激活区域的能力可响应。
     */
    MINION_SOLD,

    /**
     * 招募阶段吞食酒馆随从并获得属性后触发。source 是吞食者，target 是被吞食的商品。
     * lastKnown 保留该商品离开酒馆前的状态。
     */
    TAVERN_MINION_CONSUMED,

    /**
     * 酒馆支付购买费用后、商品移入手牌前触发。source 是购买玩家，target 仍是酒保控制的商品。
     * amount 为实付铸币，以生命值购买时为零。此时场上激活的能力先结算，随后处理商品入手及三连。
     */
    TAVERN_PURCHASE_PAID,

    /**
     * 招募阶段商品入手并结算三连后触发。source 是购买玩家，target 是买入的普通或金色商品实体。
     * amount 为实付铸币，lastKnown 保留商品刚入手时的状态，即使该实体随后用于三连。
     */
    TAVERN_CARD_BOUGHT,

    /**
     * 酒馆玩家完成一次卡牌发现时触发。source 为发现者的玩家实体，target 为产生发现的能力来源。
     */
    TAVERN_CARD_DISCOVERED,
    /**
     * 玩家花费铸币后触发。source 是玩家，amount 是实付铸币数。
     */
    TAVERN_GOLD_SPENT,

    /**
     * 一张鲜血宝石在招募阶段对目标随从结算完毕。source 为使用宝石的牌，target 为接受宝石的随从。
     */
    BLOOD_GEM_PLAYED,

    /**
     * 招募阶段法术开始施放时触发。source 是法术，target 与 spellTarget 是所选的首个目标。
     */
    TAVERN_SPELL_CAST_STARTED,

    /**
     * 招募阶段的法术从手牌或由卡牌效果施放并结算后触发。
     * source 是法术实体，target 与 spellTarget 是所选的首个目标。无目标法术的两者为空。
     */
    TAVERN_SPELL_CAST,

    /**
     * 招募阶段购得饰品并替换槽位后触发。source 是购买玩家，target 是已经变身的饰品槽位。
     */
    TRINKET_ACQUIRED,

    /**
     * 手牌被效果弃掉时触发。source 为弃牌效果的来源，target 为被弃的牌。
     * lastKnown 保留弃牌前的手牌状态，能力的响应资格在离手前确定。
     */
    DISCARDED,

    /**
     * 交易入库并完成抽牌后触发。source 和 target 均为交易的牌，lastKnown 为其离开手牌前的状态。
     */
    TRADED,

    /**
     * 随从结束休眠后触发。source 和 target 均为刚唤醒的随从。
     */
    AWAKENED,

    /**
     * 场上随从结算自身的酒馆战斗开始能力时派发。source 和 target 均为该随从。
     * 一场战斗中每个开场来源按顺序单独结算，开场期间召唤的随从不加入本次队列。
     */
    TAVERN_COMBAT_STARTED,

    /**
     * 酒馆战斗中，场上的随从见证一个友方随从死亡。仅向该随从当时存活且启用的监听能力派发。
     * source 为监听随从，target 为死亡随从，amount 为该能力在本场战斗中见证的友方随从死亡数。
     */
    TAVERN_FRIENDLY_MINION_DIED,

    /**
     * 一个酒馆亡语结算完毕。source 和 target 均为亡语持有者，lastKnown 保留触发时的归属。
     */
    TAVERN_DEATHRATTLE_RESOLVED,

    /**
     * 场上随从失去圣盾后触发。source 和 target 均为失去圣盾的随从。
     * 被圣盾抵消的伤害不会触发 DAMAGED。
     */
    DIVINE_SHIELD_LOST,

    /**
     * 目标的圣盾抵消一次伤害时触发。target 为受到保护的角色，amount 为抵消的伤害量。
     */
    DIVINE_SHIELD_PREVENTED_DAMAGE,

    /**
     * 酒馆玩家获得一张手牌时触发。source 和 target 均为入手的牌，lastKnown 保留它入手时的状态。
     */
    HAND_CARD_ADDED,

    /**
     * 酒馆随从完成磁力合体时触发。source 为磁力来源，target 为接受合体的随从。
     */
    MAGNETIZED,

    /**
     * 酒馆战场随从每获得一个此前没有的额外关键词时触发。target 为该随从，amount 为 1。
     */
    BONUS_KEYWORD_GAINED,

    /**
     * 酒馆战场随从的攻击力变化时触发。target 为该随从，amount 为变化后的攻击力。
     */
    MINION_ATTACK_CHANGED,

    /**
     * 酒馆在场随从的生命上限增加，amount 为获得的生命值。
     */
    TAVERN_HEALTH_GAINED,

    /**
     * 酒馆战斗的随从攻击全部结束时触发一次，仍在战场的随从可以响应。
     */
    TAVERN_COMBAT_ENDED,

    /**
     * 因己方战场已满而无法召唤随从时触发。source 为将要接收随从的玩家实体。
     */
    EXCESS_SUMMON
}

/** AFTER_EVENT 在事件发生时冻结候选，再按结算顺序执行。首版 BEFORE_EVENT 显式不支持。 */
enum class TriggerWindowEnum { AFTER_EVENT, BEFORE_EVENT }

/** SNAPSHOT 允许已进入队列的能力在来源离场后继续；REQUIRE_ACTIVE 在执行时要求来源仍激活。 */
enum class TriggerSourcePolicyEnum { SNAPSHOT, REQUIRE_ACTIVE }
/**
 * 事件触发能力的触发条件和结算时机。
 */
data class TriggerSpec(
    /**
     * 监听的事件类别。
     */
    val event: EventKindEnum,
    /**
     * 事件触发时需要满足的条件。
     */
    val condition: RuleCondition = RuleCondition.Always,
    /**
     * 能力相对事件的结算时机。
     */
    val window: TriggerWindowEnum = TriggerWindowEnum.AFTER_EVENT,
    /**
     * 来源离场后是否仍执行已排队能力。
     */
    val sourcePolicy: TriggerSourcePolicyEnum = TriggerSourcePolicyEnum.SNAPSHOT,
)

/** INSTANCE 保留至能力消失；TURN 在每个新回合开始时恢复声明初值。 */
enum class MemoryScopeEnum { INSTANCE, TURN }

/**
 * 卡牌能力的静态定义，包含目标、条件和效果；运行中的计数由 AbilityInstance 保存。
 */
class AbilityDefinition(
    /**
     * 能力定义的标识。
     */
    val id: AbilityId,
    /**
     * 能力的触发或使用类别。
     */
    val kind: AbilityKindEnum,
    targets: List<TargetSpec> = emptyList(),
    /**
     * 能力执行时结算的效果程序。
     */
    val program: EffectProgram = EffectProgram.EMPTY,
    /**
     * 触发能力的事件条件；没有触发声明时为 null。
     */
    val trigger: TriggerSpec? = null,
    /**
     * 能力生效需要满足的条件。
     */
    val condition: RuleCondition = RuleCondition.Always,
    /**
     * 能力提供的光环定义；没有光环时为 null。
     */
    val aura: AuraDefinition? = null,
    memoryDefaults: Map<String, Int> = emptyMap(),
    activeZones: Set<String> = setOf("PLAY"),
    memoryScopes: Map<String, MemoryScopeEnum> = emptyMap(),
) {
    /**
     * 使用能力时需要提供的目标声明。
     */
    val targets = frozenList(targets)

    /** 仅用于新创建的能力实例，不代替历史计数的恢复。 */
    val memoryDefaults = frozenMap(memoryDefaults)

    /** 未指定周期的声明按 INSTANCE 处理。 */
    val memoryScopes = frozenMap(memoryScopes)
    /**
     * 能力可以生效的协议区域名称。
     */
    val activeZones: Set<String> = java.util.Set.copyOf(activeZones)
}

/** 卡牌基础属性仅供生成实体；导入实时实体时保留日志提供的当前属性。 */
class CardRuleDefinition(
    /**
     * 此规则所属的卡牌编号。
     */
    val cardId: CardId,
    baseTags: Map<String, String> = emptyMap(),
    abilities: List<AbilityDefinition> = emptyList(),
    unsupportedFeatures: Set<String> = emptySet(),
    baseRaces: Set<CardRaceEnum>? = null,
    /**
     * 酒馆中将三个普通随从合成的金色卡号。没有已确认的对应关系时为 null。
     */
    val tavernGoldenCardId: CardId? = null,
    /**
     * 饰品在卡库中的 DBF 编号，取得饰品时写入英雄对应的饰品槽位标签。
     */
    val tavernTrinketDbfId: Int? = null,
    /**
     * 双生法术成功施放时放回原手牌位置的印刷副本卡号。
     */
    val twinspellCopy: CardId? = null,
    /**
     * 酒馆法术的 DBF 编号，用于恢复玩家最近施放的酒馆法术。
     */
    val tavernSpellDbfId: Int? = null,
    /**
     * 从手牌打出此牌时，己方战场至少需要一个随从或地标空位。
     */
    val requiresBoardSpace: Boolean = false,
) {
    /**
     * 用于生成实体的基础协议标签。
     */
    val baseTags = frozenMap(baseTags)

    /**
     * 完整的印刷种族；null 表示未知，空集合表示没有种族，不用于补全实时观测。
     */
    val baseRaces: Set<CardRaceEnum>? = baseRaces?.let { java.util.Set.copyOf(it) }
    /**
     * 卡牌固有能力定义。
     */
    val abilities = frozenList(abilities)
    /**
     * 此卡牌规则中尚不支持的机制。
     */
    val unsupportedFeatures: Set<String> = java.util.Set.copyOf(unsupportedFeatures)
}

/**
 * 已冻结的插件规则包。include 合并时冲突必须显式使用 overrideCard。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class RuleSet private constructor(
    /**
     * 规则包版本标识。
     */
    val version: String,
    definitions: Map<CardId, Lazy<CardRuleDefinition>>,
    overrides: Set<CardId>,
    tavernSpellDbfIds: Map<CardId, Int>,
) {
    private val definitions = frozenMap(definitions)
    private val tavernSpellDbfIds = frozenMap(tavernSpellDbfIds.filterKeys(definitions::containsKey))
    /**
     * 按卡牌编号查询规则定义；规则值按需加载。
     */
    val cards: Map<CardId, CardRuleDefinition> = java.util.Collections.unmodifiableMap(
        object : AbstractMap<CardId, CardRuleDefinition>() {
            override val size get() = this@RuleSet.definitions.size
            override val keys get() = this@RuleSet.definitions.keys
            override fun containsKey(key: CardId) = this@RuleSet.definitions.containsKey(key)
            override fun get(key: CardId) = this@RuleSet.definitions[key]?.value
            override val entries: Set<Map.Entry<CardId, CardRuleDefinition>> =
                object : AbstractSet<Map.Entry<CardId, CardRuleDefinition>>() {
                    override val size get() = this@RuleSet.definitions.size
                    override fun iterator(): Iterator<Map.Entry<CardId, CardRuleDefinition>> =
                        this@RuleSet.definitions.asSequence().map {
                            java.util.AbstractMap.SimpleImmutableEntry(it.key, it.value.value)
                        }.iterator()
                }
        }
    )
    /**
     * 在合并时显式声明覆盖的卡牌编号。
     */
    val overrides: Set<CardId> = java.util.Set.copyOf(overrides)

    /**
     * 按卡号查询规则；未注册时返回 null。
     */
    operator fun get(cardId: CardId): CardRuleDefinition? = cards[cardId]

    /**
     * 查询可空卡号；卡号未知或未注册时返回 null。
     */
    fun find(cardId: CardId?): CardRuleDefinition? = cardId?.let(cards::get)

    /**
     * 从协议记录的 DBF 编号查找已注册的酒馆法术。规则包缺少唯一对应卡号时返回 null。
     */
    fun tavernSpellCardId(dbfId: Int): CardId? = tavernSpellDbfIds.entries.singleOrNull { it.value == dbfId }?.key

    /**
     * 当前规则优先，缺少的卡号使用后备规则；合并不触发规则加载。
     */
    fun withFallback(fallback: RuleSet): RuleSet {
        if (fallback.cards.isEmpty()) return this
        if (cards.isEmpty()) return fallback
        return RuleSet("${fallback.version}+$version", fallback.definitions + definitions,
            fallback.overrides + definitions.keys, (fallback.tavernSpellDbfIds - definitions.keys) + tavernSpellDbfIds)
    }

    /**
     * 收集卡牌规则并构建不可变规则包。
     */
    class Builder(private val version: String) {
        private val cards = linkedMapOf<CardId, Lazy<CardRuleDefinition>>()
        private val overrides = linkedSetOf<CardId>()
        private val tavernSpellDbfIds = linkedMapOf<CardId, Int>()

        /**
         * 合入规则包，保留其中的显式覆盖标记；未声明覆盖的冲突会报错。
         */
        fun include(rules: RuleSet) {
            rules.definitions.forEach { (id, definition) -> add(id, definition, id in rules.overrides, rules.tavernSpellDbfIds[id]) }
        }

        /**
         * 注册卡牌定义；相同卡号已存在时抛出异常。
         */
        fun card(definition: CardRuleDefinition) = add(definition.cardId, lazyOf(definition), false, definition.tavernSpellDbfId)

        /**
         * 注册并标记为显式覆盖，允许替换同一卡号的定义。
         */
        fun overrideCard(definition: CardRuleDefinition) = add(definition.cardId, lazyOf(definition), true, definition.tavernSpellDbfId)
        private fun add(cardId: CardId, definition: Lazy<CardRuleDefinition>, override: Boolean, tavernSpellDbfId: Int?) {
            if (!override && cardId in cards)
                throw IllegalArgumentException("卡牌规则重复，覆盖必须显式声明：$cardId")
            cards[cardId] = definition
            if (tavernSpellDbfId == null) tavernSpellDbfIds.remove(cardId) else tavernSpellDbfIds[cardId] = tavernSpellDbfId
            if (override) overrides += cardId
        }

        /**
         * 冻结当前卡牌定义与覆盖标记，构建规则包。
         */
        fun build() = RuleSet(version, cards, overrides, tavernSpellDbfIds)
    }

    companion object {
        private val EMPTY = Builder("empty").build()

        /**
         * 返回不包含任何卡牌规则的共享不可变规则包。
         */
        fun empty(): RuleSet = EMPTY

        /**
         * 每张卡在首次查询规则值时加载并缓存；查询卡号、数量或合并规则包不触发加载。
         * tavernSpellDbfIds 可提供酒馆法术卡号与 DBF 编号的对应关系，以恢复已导入的施法历史。
         */
        fun lazy(version: String, cardIds: Collection<CardId>, tavernSpellDbfIds: Map<CardId, Int> = emptyMap(),
                 load: (CardId) -> CardRuleDefinition): RuleSet =
            RuleSet(version, cardIds.associateWith { id -> kotlin.lazy { load(id) } }, emptySet(), tavernSpellDbfIds)

        /**
         * 从卡牌定义集合构建规则包；不允许重复卡号。
         */
        fun of(version: String, cards: Collection<CardRuleDefinition>): RuleSet =
            Builder(version).apply { cards.forEach { card(it) } }.build()
    }
}

/**
 * 死亡与离场事件使用的最后有效实体信息。
 */
data class LastKnownEntity(
    /**
     * 离场前的实体状态。
     */
    val entity: SimEntity,
    /**
     * 最后已知的区域位置；未知时为 null。
     */
    val position: Int?,
    /**
     * 最后已知的控制者 ID；未知时为 null。
     */
    val controllerId: PlayerId?,
    /**
     * 死亡实体从战场移除时的位置，从 1 开始，已扣除同批先移除的左侧实体。其他事件或位置未知时为 null。
     */
    val positionAtDeath: Int? = null,
    /**
     * 受伤事件中，目标在该次伤害结算后是否已被标记消灭，例如受到剧毒随从的伤害。
     */
    val markedForDestruction: Boolean = false,
)

/** 事件顺序是模拟逻辑顺序，不使用系统时间。 */
data class SimulationEvent(
    /**
     * 事件类别。
     */
    val kind: EventKindEnum,
    /**
     * 事件来源；没有或未知时为 null。
     */
    val source: SimEntityRef? = null,
    /**
     * 事件目标；没有或未知时为 null。
     */
    val target: SimEntityRef? = null,
    /**
     * 事件关联的数值。构筑模式的 CARD_PLAYED 提供出牌时实际支付的法力值。无适用数值时为 null。
     */
    val amount: Int? = null,
    /**
     * 实体离场时的最后有效信息；没有时为 null。
     */
    val lastKnown: LastKnownEntity? = null,
    /**
     * 事件在模拟中的逻辑顺序。
     */
    val order: Long = 0,
    /**
     * CARD_PLAYED 和 CARD_RESOLVED 事件中施法者声明的法术主目标。无目标法术及其他事件没有此值。
     */
    val spellTarget: SimEntityRef? = null,
    /**
     * 此次出牌或出牌完成事件是否由己方招募时施放的酒馆法术产生。
     */
    val tavernSpell: Boolean = false,
    /**
     * 无法入场的随从在尝试召唤时的种族。仅 EXCESS_SUMMON 事件提供。
     */
    val excessSummonRaces: Set<CardRaceEnum>? = null,
)

/**
 * 结算轨迹保存能力和效果来源，供测试、调试及策略诊断。
 * @author 肖嘉威
 * @date 2026/10/25
 */
data class TraceEntry(
    /**
     * 记录在结算中的顺序。
     */
    val order: Long,
    /**
     * 供诊断使用的记录说明。
     */
    val message: String,
    /**
     * 对应的来源实体；未知时为 null。
     */
    val source: SimEntityRef? = null,
    /**
     * 对应的能力定义 ID；未知时为 null。
     */
    val abilityId: AbilityId? = null,
    /**
     * 对应的模拟事件；没有时为 null。
     */
    val event: SimulationEvent? = null,
)

/**
 * 按结算顺序保存的不可变轨迹，供策略诊断或测试查看。
 */
class ResolutionTrace(entries: List<TraceEntry> = emptyList()) {
    /**
     * 按结算顺序排列的轨迹记录。
     */
    val entries = frozenList(entries)

    companion object {
        /**
         * 不包含记录的轨迹。
         */
        val EMPTY = ResolutionTrace()
    }
}
