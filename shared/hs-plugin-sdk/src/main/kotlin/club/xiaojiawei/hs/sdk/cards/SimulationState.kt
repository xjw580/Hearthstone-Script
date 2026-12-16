package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.EntityId
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.ChoiceSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.FlagStateEnum

/**
 * 模拟引用与实时实体编号分离，生成实体不会冒充日志实体。
 * @author 肖嘉威
 * @date 2026/10/25
 */
sealed interface SimEntityRef {
    /**
     * 对应日志中实体的模拟引用。
     */
    data class Observed(
        /**
         * 日志实体 ID。
         */
        val entityId: EntityId,
    ) : SimEntityRef
    /**
     * 模拟分支生成的实体引用。
     */
    data class Generated(
        /**
         * 模拟生成实体的 ID。
         */
        val id: GeneratedEntityId,
    ) : SimEntityRef
}

internal fun <T> frozenList(values: Collection<T>): List<T> = java.util.List.copyOf(values)
internal fun <K, V> frozenMap(values: Map<K, V>): Map<K, V> =
    java.util.Collections.unmodifiableMap(LinkedHashMap(values))

/**
 * 实体当前拥有的能力；记忆跟随分支复制，不存放在插件实例中。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class AbilityInstance private constructor(
    /**
     * 能力实例的标识。
     */
    val id: AbilityInstanceId,
    /**
     * 此实例使用的能力定义。
     */
    val definition: AbilityDefinition,
    /**
     * 当前拥有能力的模拟实体。
     */
    val owner: SimEntityRef,
    /**
     * 能力是实体固有还是后续授予。
     */
    val origin: AbilityOriginEnum = AbilityOriginEnum.INTRINSIC,
    /**
     * 授予能力的来源；未知或没有来源时为 null。
     */
    val source: SimEntityRef? = null,
    /**
     * 能力获得顺序；未知时为 null。
     */
    val acquiredOrder: Long? = null,
    memory: Map<String, Int> = definition.memoryDefaults,
    /**
     * 此能力实例是否启用。
     */
    val enabled: Boolean = true,
    /**
     * 授予此能力的附魔实例 ID；没有时为 null。
     */
    val enchantmentId: EnchantmentInstanceId? = null,
    sourceScriptData: Map<String, Int>,
) {
    /**
     * 创建一个绑定到当前拥有者的能力，数值脚本默认读取拥有者的标签。
     */
    constructor(
        id: AbilityInstanceId, definition: AbilityDefinition, owner: SimEntityRef,
        origin: AbilityOriginEnum = AbilityOriginEnum.INTRINSIC, source: SimEntityRef? = null,
        acquiredOrder: Long? = null, memory: Map<String, Int> = definition.memoryDefaults,
        enabled: Boolean = true, enchantmentId: EnchantmentInstanceId? = null,
    ) : this(id, definition, owner, origin, source, acquiredOrder, memory, enabled, enchantmentId, emptyMap())

    /**
     * 能力随磁力合体转移时保留的来源脚本数值，独立于新拥有者的同名标签。
     */
    val sourceScriptData = frozenMap(sourceScriptData)

    /**
     * 绑定能力来源的脚本数值。已从更早来源继承的数值继续生效。
     */
    fun bindSourceScriptData(values: Map<String, Int>) = AbilityInstance(id, definition, owner, origin, source,
        acquiredOrder, memory, enabled, enchantmentId, values + sourceScriptData)

    /**
     * 此能力实例当前保存的整数记忆。
     */
    val memory = frozenMap(memory)

    /**
     * 创建修改指定字段后的不可变副本；未传入的字段保持原值，原对象不变。
     */
    fun copy(
        id: AbilityInstanceId = this.id, definition: AbilityDefinition = this.definition,
        owner: SimEntityRef = this.owner, origin: AbilityOriginEnum = this.origin,
        source: SimEntityRef? = this.source, acquiredOrder: Long? = this.acquiredOrder,
        memory: Map<String, Int> = this.memory, enabled: Boolean = this.enabled,
        enchantmentId: EnchantmentInstanceId? = this.enchantmentId,
    ) = AbilityInstance(id, definition, owner, origin, source, acquiredOrder, memory, enabled, enchantmentId, sourceScriptData)
}

/**
 * 能力属于实体固有能力还是后续授予。
 */
enum class AbilityOriginEnum { INTRINSIC, GRANTED }
/**
 * 效果或附魔的持续时间。
 */
enum class EffectDurationEnum {
    PERMANENT, END_OF_TURN, WHILE_SOURCE_IN_PLAY,

    /**
     * 酒馆招募结束后继续生效，在下一次招募的回合开始能力结算前移除。
     */
    UNTIL_NEXT_RECRUIT,

    /**
     * 永久附魔。酒馆战斗中授予原阵容随从时，其招募实体也获得该附魔。
     */
    THROUGH_TAVERN_COMBAT
}

/**
 * 附魔实例保留来源、持续时间和可移除属性。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class EnchantmentInstance
/**
 * 恢复一次附魔。assignedStats 记录永久且可沉默的攻击力或生命值赋值。
 */
@JvmOverloads constructor(
    /**
     * 附魔实例的标识。
     */
    val id: EnchantmentInstanceId,
    /**
     * 附魔来源；未知或没有来源时为 null。
     */
    val source: SimEntityRef?,
    /**
     * 此实例使用的附魔定义。
     */
    val definition: EnchantmentDefinition,
    /**
     * 附魔获得顺序；未知时为 null。
     */
    val acquiredOrder: Long?,
    assignedStats: Map<String, Int>,
    /**
     * 玩家的限次手牌费用附魔还能作用的出牌次数，其他附魔为空。
     */
    val remainingCardCostUses: Int? = null,
) {
    /**
     * 此次附魔直接设定的属性值，按附魔顺序覆盖更早的数值修正。
     */
    val assignedStats = frozenMap(assignedStats)

    init {
        if (assignedStats.isNotEmpty()) {
            require(definition.duration == EffectDurationEnum.PERMANENT && definition.removableBySilence)
            require(assignedStats.all { (tag, value) -> (tag == "ATK" || tag == "HEALTH") && value >= 0 })
        }
    }

    /**
     * 创建仅应用附魔定义中的属性修正和能力的实例。
     */
    constructor(
        id: EnchantmentInstanceId,
        source: SimEntityRef?,
        definition: EnchantmentDefinition,
        acquiredOrder: Long? = null
    ) : this(id, source, definition, acquiredOrder, emptyMap())
}

/**
 * 无法仅由当前布尔 Tag 还原的回合进度；null 保留未知，不推定已等待次数。
 * @author 肖嘉威
 * @date 2026/10/25
 */
data class EntityTurnState(
    /** 地标仍需经历几次控制者的回合开始刷新；0 表示已可用，null 表示进度未知。 */
    val locationRefreshesRemaining: Int? = null,
    /** 当前控制者回合结束时是否应解冻；null 表示缺少冻结时点或攻击机会等历史事实。 */
    val thawAtTurnEnd: Boolean? = null,
    /**
     * 是否仍受本次入场或控制权变化的攻击限制；null 表示缺少该历史事实。
     */
    val attackEntryRestricted: Boolean? = null,
    /**
     * 手牌是否带有回响复制效果。该牌费用最低为一，仍在手牌中时于控制者回合结束时摧毁。
     */
    val echoCopy: Boolean = false,
    /**
     * 玩家英雄本回合是否获得过护甲。null 表示此前的护甲变化未知。
     */
    val heroGainedArmor: Boolean? = null,
    /**
     * 玩家英雄本回合是否获得或失去过护甲。null 表示此前的护甲变化未知。
     */
    val heroArmorChanged: Boolean? = null,
)

/**
 * 仅属于模拟分支的实体。缺少的 Tag 保持缺少，不填充猜测值。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class SimEntity(
    /**
     * 模拟分支内的实体引用。
     */
    val ref: SimEntityRef,
    /**
     * 卡牌定义编号；未知时为 null。
     */
    val cardId: CardId?,
    tags: Map<String, String>,
    abilities: List<AbilityInstance> = emptyList(),
    enchantments: List<EnchantmentInstance> = emptyList(),
    /**
     * 实体入场顺序；未知时为 null。
     */
    val enteredOrder: Long? = null,
    /**
     * 无法仅从标签还原的回合进度。
     */
    val turnState: EntityTurnState = EntityTurnState(),
    races: Set<CardRaceEnum>? = null,
    unknownKeywordOrigins: Set<String> = emptySet(),
    /**
     * 玩家在当前已知战吼光环以外的基础额外次数。为 null 时允许从快照恢复。
     */
    val battlecriesBeforeAuras: Int? = null,
) {
    /**
     * 当前关键字来源未恢复的属性；正数观测不代表来源数量，沉默也不能证明不可移除来源已消失。
     */
    val unknownKeywordOrigins: Set<String> = java.util.Set.copyOf(unknownKeywordOrigins)
    /**
     * 当前已知的协议标签。
     */
    val tags = frozenMap(tags)

    /**
     * 完整的当前种族；null 表示未知，空集合表示没有种族。
     */
    val races: Set<CardRaceEnum>? = races?.let { java.util.Set.copyOf(it) }
    /**
     * 当前实体的能力实例。
     */
    val abilities = frozenList(abilities)
    /**
     * 当前实体的附魔实例。
     */
    val enchantments = frozenList(enchantments)
    /**
     * 控制者玩家 ID；标签缺失时为 null。
     */
    val controllerId: PlayerId? get() = tags["CONTROLLER"]?.toInt()
    /**
     * 所在区域的协议名称；标签缺失时为 null。
     */
    val zone: String? get() = tags["ZONE"]
    /**
     * 区域内的协议位置；标签缺失时为 null。
     */
    val position: Int? get() = tags["ZONE_POSITION"]?.toInt()

    /**
     * 读取有效数值。攻击力与手牌费用最低为零，手牌中回响复制的费用最低为一。
     */
    fun number(tag: String): Int? = tags[tag]?.toInt()?.let { value ->
        when {
            tag == "ATK" -> value.coerceAtLeast(0)
            tag == "COST" && turnState.echoCopy && zone == "HAND" -> value.coerceAtLeast(1)
            tag == "COST" && (zone == "HAND" || BattlegroundsActions.buttonKind(cardId) in
                    setOf(BattlegroundsActions.ButtonKindEnum.BUY_MINION, BattlegroundsActions.ButtonKindEnum.BUY_SPELL)) ->
                value.coerceAtLeast(0)
            else -> value
        }
    }

    /**
     * 创建修改指定字段后的不可变副本；未传入的字段保持原值，原对象不变。
     */
    fun copy(
        ref: SimEntityRef = this.ref, cardId: CardId? = this.cardId,
        tags: Map<String, String> = this.tags, abilities: List<AbilityInstance> = this.abilities,
        enchantments: List<EnchantmentInstance> = this.enchantments,
        enteredOrder: Long? = this.enteredOrder,
        turnState: EntityTurnState = this.turnState,
        races: Set<CardRaceEnum>? = this.races,
        unknownKeywordOrigins: Set<String> = this.unknownKeywordOrigins,
        battlecriesBeforeAuras: Int? = this.battlecriesBeforeAuras,
    ) = SimEntity(ref, cardId, tags, abilities, enchantments, enteredOrder, turnState, races, unknownKeywordOrigins, battlecriesBeforeAuras)
}

/** 已包含在观测属性中的光环贡献，供引擎后续按差量更新。 */
class AuraContribution(
    /**
     * 产生光环的能力实例 ID。
     */
    val abilityId: AbilityInstanceId,
    /**
     * 光环来源实体。
     */
    val source: SimEntityRef,
    /**
     * 接受光环修正的实体。
     */
    val target: SimEntityRef,
    modifiers: Map<String, Int>,
) {
    /**
     * 已包含在目标观测中的标签修正量。
     */
    val modifiers = frozenMap(modifiers)
}

/**
 * 等候手牌空位的塑造法术。
 */
data class PendingSpellcraft(
    /**
     * 生成本次法术的随从实体。
     */
    val source: SimEntityRef,
    /**
     * 此次生成的普通或金色法术卡号。
     */
    val cardId: CardId,
    /**
     * 法术待发时已确定的奖励等级，仅逐回合提升等级的塑造法术使用。
     */
    val tier: Int? = null,
)

/**
 * 酒馆商品在本局中累积的永久属性加成。
 */
data class TavernShopBuff(
    /**
     * 额外攻击力。
     */
    val attack: Int,
    /**
     * 额外生命值。
     */
    val health: Int,
) {
    init { require(attack >= 0 && health >= 0) }
}

/**
 * 酒馆招募分支的玩家、商品、按钮及初始客户端选项。
 */
class RecruitState(
    /**
     * 招募方的协议玩家编号。
     */
    val playerId: PlayerId,
    /**
     * 承载商店商品的协议玩家编号。
     */
    val shopkeeperId: PlayerId,
    /**
     * 导入快照的最大实体编号，后续编号供本分支的生成实体使用。
     */
    val lastObservedId: EntityId,
    actions: List<GameAction>?,
    buyButtons: Map<EntityId, EntityId> = emptyMap(),
    shopButtons: Set<EntityId> = emptySet(),
    blockedHandCards: Set<EntityId> = emptySet(),
    /**
     * 调用方为当前分支提供的实际共享池和席位。公开观测没有完整卡池时为空。
     */
    val pool: TavernPool? = null,
    tripleRewards: Map<SimEntityRef, FlagStateEnum> = emptyMap(),
    /**
     * 本次饰品选择的槽位、候选实体和提交状态，选择完成后保留已选实体。
     */
    val trinketOffer: ChoiceSnapshot? = null,
    heroPowers: Set<EntityId> = emptySet(),
    choiceBranches: Map<EntityId, Map<EntityId, Int>> = emptyMap(),
    choiceDisplays: Set<EntityId> = emptySet(),
    pendingSpellcraft: List<PendingSpellcraft>? = emptyList(),
    pendingGold: Map<Int, Int> = emptyMap(),
    /**
     * 己方本局已施放的深沉蓝调次数。导入时记录不完整则为 null。
     */
    val deepBluesPlayed: Int? = 0,
    /**
     * 初始观测缺少整局施法次数时，记录其后本分支已结算的己方法术数。
     */
    val spellsCastSinceImport: Int = 0,
    shopBuffs: Map<CardRaceEnum?, TavernShopBuff?> = emptyMap(),
    /**
     * 当前时空扭曲商店的选择。实时导入的商店通过下一次观测更新货架。
     * 独立模拟伊特努丝首轮时，购买后继续从剩余商品中选择，离开或买尽可负担的商品后结束首轮。
     */
    val timewarpOffer: ChoiceSnapshot? = null,
    usedMinionActivations: Set<SimEntityRef> = emptySet(),
) {
    /**
     * 本次招募已耗用发动机会或当前观测未提供发动机会的场上随从。
     */
    val usedMinionActivations: Set<SimEntityRef> = java.util.Set.copyOf(usedMinionActivations)

    /**
     * 各种族酒馆随从的累计加成。空键表示所有随从，空值表示观测有加成但缺少总量。
     */
    val shopBuffs = frozenMap(shopBuffs)

    /**
     * 已安排的铸币奖励。键为距离发放尚余的己方招募回合数，值为该次应发的铸币。
     */
    val pendingGold = frozenMap(pendingGold)

    init {
        require(this.pendingGold.all { (turns, amount) -> turns > 0 && amount >= 0 })
        require(deepBluesPlayed == null || deepBluesPlayed >= 0)
        require(spellsCastSinceImport >= 0)
    }

    /**
     * 等待空位的塑造法术，按发放顺序排列。满手牌快照缺少发放历史时为 null。
     */
    val pendingSpellcraft = pendingSpellcraft?.let(::frozenList)
    /**
     * 客户端提供的初始动作。执行一步后为 null，此时通过会话查询分支候选。
     */
    val actions = actions?.let(::frozenList)
    /**
     * 可购买商品实体与其对应购买按钮的协议编号，购买价格由按钮提供。
     */
    val buyButtons = frozenMap(buyButtons)
    /**
     * 客户端已提供的出售、刷新、冻结或升级按钮编号。
     */
    val shopButtons: Set<EntityId> = java.util.Set.copyOf(shopButtons)
    /**
     * 初始手牌中受未建模客户端条件限制的实体编号。
     */
    val blockedHandCards: Set<EntityId> = java.util.Set.copyOf(blockedHandCards)
    /**
     * 当前客户端选项中可以按费用和目标推演的招募英雄技能实体编号。
     */
    val heroPowers: Set<EntityId> = java.util.Set.copyOf(heroPowers)
    /**
     * 客户端允许使用的抉择分支实体编号及其在规则选项中的索引。
     */
    val choiceBranches = frozenMap(choiceBranches.mapValues { frozenMap(it.value) })
    /**
     * 客户端在待出牌抉择选项中展示的临时实体编号。
     */
    val choiceDisplays: Set<EntityId> = java.util.Set.copyOf(choiceDisplays)
    /**
     * 金色随从打出时的奖励领取资格。分支合成为 TRUE，观测缺少领取记录时为 UNKNOWN。
     */
    val tripleRewards = frozenMap(tripleRewards)

    /**
     * 将本分支实体转换为招募模拟动作使用的正整数编号。
     * 生成实体的动作编号仅供模拟会话使用。
     */
    fun actionId(ref: SimEntityRef): EntityId = when (ref) {
        is SimEntityRef.Observed -> ref.entityId
        is SimEntityRef.Generated -> Math.toIntExact(Math.addExact(lastObservedId.toLong(), ref.id))
    }

    /**
     * 将当前招募分支中的动作编号还原为实体引用。
     */
    fun reference(actionId: EntityId): SimEntityRef =
        if (actionId <= lastObservedId) SimEntityRef.Observed(actionId)
        else SimEntityRef.Generated(actionId.toLong() - lastObservedId)

    /**
     * 复制招募上下文并更新当前客户端选项或商品购买按钮映射。
     */
    fun copy(actions: List<GameAction>? = this.actions, buyButtons: Map<EntityId, EntityId> = this.buyButtons,
             shopButtons: Set<EntityId> = this.shopButtons, pool: TavernPool? = this.pool,
             tripleRewards: Map<SimEntityRef, FlagStateEnum> = this.tripleRewards,
             trinketOffer: ChoiceSnapshot? = this.trinketOffer,
             pendingSpellcraft: List<PendingSpellcraft>? = this.pendingSpellcraft,
             pendingGold: Map<Int, Int> = this.pendingGold, deepBluesPlayed: Int? = this.deepBluesPlayed,
             spellsCastSinceImport: Int = this.spellsCastSinceImport,
             shopBuffs: Map<CardRaceEnum?, TavernShopBuff?> = this.shopBuffs,
             timewarpOffer: ChoiceSnapshot? = this.timewarpOffer,
             usedMinionActivations: Set<SimEntityRef> = this.usedMinionActivations,
             heroPowers: Set<EntityId> = this.heroPowers,
             blockedHandCards: Set<EntityId> = this.blockedHandCards) =
        RecruitState(playerId, shopkeeperId, lastObservedId, actions, buyButtons, shopButtons, blockedHandCards,
            pool, tripleRewards, trinketOffer, heroPowers, choiceBranches, choiceDisplays, pendingSpellcraft, pendingGold, deepBluesPlayed, spellsCastSinceImport, shopBuffs, timewarpOffer, usedMinionActivations)
}

/**
 * 不可变模拟状态，真实版本仅用于追踪来源，不能发布为实时观测。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class SimulationState(
    /**
     * 用于创建此模拟状态的实时观测版本。
     */
    val originVersion: StateVersion,
    entities: Map<SimEntityRef, SimEntity>,
    /**
     * 当前回合玩家 ID；未知时为 null。
     */
    val currentPlayerId: PlayerId?,
    /**
     * 当前游戏步骤的协议名称。
     */
    val step: String,
    /**
     * 当前回合数；未知时为 null。
     */
    val turn: Int? = null,
    /**
     * 下一个生成实体使用的标识。
     */
    val nextEntityId: GeneratedEntityId = 1,
    /**
     * 下一个能力实例使用的标识。
     */
    val nextAbilityId: AbilityInstanceId = 1,
    /**
     * 模拟分支的随机数状态。
     */
    val randomState: Long = 0,
    /**
     * 模拟使用的规则包版本；未知时为 null。
     */
    val ruleVersion: String? = null,
    auraContributions: List<AuraContribution> = emptyList(),
    /**
     * 酒馆招募视角及其动作，普通对局为空。
     */
    val recruit: RecruitState? = null,
    authorizedTrades: List<SimEntityRef.Observed> = emptyList(),
) {
    /**
     * 此观测的客户端选项明确允许交易的手牌。分支完成一次动作后清空。
     */
    val authorizedTrades = frozenList(authorizedTrades)

    internal var settledCombat: TavernCombatResult? = null
        private set

    /**
     * 通过 [openTavernCombat] 建立的参战分支及其后续状态携带双方的招募来源。
     */
    var tavernCombatOrigins: TavernCombatOrigins? = null
        internal set

    /**
     * 本场战斗明确授予原阵容随从的永久附魔，以战斗实体引用索引，按获得顺序保存。
     */
    var tavernCombatEnchantments: Map<SimEntityRef, List<EnchantmentInstance>> = emptyMap()
        private set

    /**
     * 原阵容随从在本场战斗中推进的使命，键为其战斗引用。
     */
    var tavernCombatMissions: Map<SimEntityRef, TavernMissionProgress> = emptyMap()
        private set

    /**
     * 记录原阵容随从的原有使命能力产生的进度，供下一轮招募领取。
     */
    fun withTavernCombatMission(
        target: SimEntityRef,
        ability: AbilityInstanceId,
        progress: TavernMissionProgress,
    ): SimulationState {
        val origins = tavernCombatOrigins ?: return this
        if (target !in origins.warband || ability >= origins.firstAbilityId) return this
        return copy().also { it.tavernCombatMissions = frozenMap(tavernCombatMissions + (target to progress)) }
    }

    /**
     * 记录战斗中原阵容随从获得的一次永久附魔，供双方在下一轮招募分别领取。
     */
    fun withTavernCombatEnchantment(target: SimEntityRef, enchantment: EnchantmentInstance): SimulationState {
        val origins = tavernCombatOrigins ?: return this
        if (target !in origins.warband) return this
        val gains = frozenList(tavernCombatEnchantments[target].orEmpty() + enchantment)
        return copy().also { it.tavernCombatEnchantments = frozenMap(tavernCombatEnchantments + (target to gains)) }
    }

    /**
     * 查找指定玩家招募实体在本场战斗中的副本。没有配对来源或实体未参战时返回 null。
     */
    fun tavernCombatEntity(playerId: PlayerId, recruitRef: SimEntityRef): SimEntity? =
        tavernCombatOrigins?.references(playerId)?.get(recruitRef)?.let(::entity)

    /**
     * 按模拟引用索引的当前实体。
     */
    val entities = frozenMap(entities)
    /**
     * 已计入观测属性的光环贡献。
     */
    val auraContributions = frozenList(auraContributions)

    /**
     * 按模拟引用查询实体；未找到时返回 null。
     */
    fun entity(ref: SimEntityRef): SimEntity? = entities[ref]

    /**
     * 按 PLAYER_ID 查找唯一玩家实体；没有或存在多个匹配时返回 null。
     */
    fun player(playerId: PlayerId): SimEntity? {
        val tavern = recruit != null || entities.values.any {
            it.tags["CARDTYPE"] == "GAME" && it.tags["BACON_IN_COMBAT_PHASE"] == "1"
        }
        return entities.values.singleOrNull { it.tags["PLAYER_ID"] == playerId.toString() &&
                (!tavern || it.tags["CARDTYPE"] == "PLAYER") }
    }

    /**
     * 在独立分支保存英雄承伤之前的战斗结果，供后续回合读取。
     */
    fun copy(tavernCombatResult: TavernCombatResult): SimulationState =
        copy().also { it.settledCombat = tavernCombatResult }

    /**
     * 创建修改指定字段后的不可变副本；未传入的字段保持原值，原对象不变。
     */
    fun copy(
        originVersion: StateVersion = this.originVersion, entities: Map<SimEntityRef, SimEntity> = this.entities,
        currentPlayerId: PlayerId? = this.currentPlayerId, step: String = this.step, turn: Int? = this.turn,
        nextEntityId: GeneratedEntityId = this.nextEntityId, nextAbilityId: AbilityInstanceId = this.nextAbilityId,
        randomState: Long = this.randomState,
        ruleVersion: String? = this.ruleVersion,
        auraContributions: List<AuraContribution> = this.auraContributions,
        recruit: RecruitState? = this.recruit,
        authorizedTrades: List<SimEntityRef.Observed> = this.authorizedTrades,
    ) = SimulationState(
        originVersion,
        entities,
        currentPlayerId,
        step,
        turn,
        nextEntityId,
        nextAbilityId,
        randomState,
        ruleVersion,
        auraContributions,
        recruit,
        authorizedTrades,
    ).also {
        it.settledCombat = settledCombat
        it.tavernCombatOrigins = tavernCombatOrigins
        it.tavernCombatEnchantments = tavernCombatEnchantments
        it.tavernCombatMissions = tavernCombatMissions
    }
}
