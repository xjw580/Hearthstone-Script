package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.CardRaceEnum

/**
 * 目标声明属于玩家动作，选择器属于结算时查询。
 * @author 肖嘉威
 * @date 2026/10/25
 */
enum class SideEnum { FRIENDLY, ENEMY, ANY }
/**
 * 目标的实体类别。
 */
enum class TargetKindEnum { CHARACTER, MINION, HERO, ENTITY }
/**
 * 效果选择目标的时机。
 */
enum class SelectionTimingEnum { WHEN_EFFECT_STARTS, BEFORE_EACH_STEP }

/**
 * 从当前赛制允许随机生成的构筑法术中筛选候选。
 */
data class RandomSpellFilter(
    /**
     * 允许的印刷费用区间，两端均包含。默认接受所有非负费用。
     */
    val costRange: IntRange = 0..Int.MAX_VALUE,
    /**
     * 要求的协议 CLASS 值。多职业法术包含该职业即可。省略时接受所有职业。
     */
    val cardClass: Int? = null,
    /**
     * 是否仅允许奥秘法术。
     */
    val secretOnly: Boolean = false,
) {
    init {
        require(!costRange.isEmpty() && costRange.first >= 0)
    }
}

/**
 * 模拟效果在结算时使用的实体选择器。
 */
sealed interface EntitySelector {
    data object Self : EntitySelector
    /**
     * 选择当前能力的控制玩家实体，用于读取手牌上限等玩家标签。
     */
    data object Controller : EntitySelector

    /**
     * 引用指定模拟实体。
     */
    data class Ref(
        /**
         * 要选择的模拟实体引用。
         */
        val ref: SimEntityRef,
    ) : EntitySelector
    /**
     * 引用已绑定的目标。
     */
    data class Chosen(
        /**
         * 目标绑定名称。
         */
        val key: String,
    ) : EntitySelector
    /**
     * 选择指定阵营的英雄。
     */
    data class Hero(
        /**
         * 英雄所属阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : EntitySelector
    /**
     * 选择指定阵营的随从。构筑战场上处于休眠状态的随从不参与选择。
     */
    data class Minions(
        /**
         * 随从所属阵营。
         */
        val side: SideEnum = SideEnum.ANY,
    ) : EntitySelector
    /**
     * 选择当前酒馆招募阶段由酒保控制、位于酒馆中的随从商品。
     */
    data object TavernMinions : EntitySelector
    /**
     * 选择己方招募阶段内，酒馆中战吼随从各自绑定的购买按钮。
     */
    data object TavernBattlecryBuyButtons : EntitySelector

    /**
     * 选取己方招募阶段货架上所有酒馆法术的购买按钮。
     */
    data object TavernSpellBuyButtons : EntitySelector

    /**
     * 选取给随从增加属性的酒馆法术对应的拖购按钮。
     */
    data object TavernStatSpellBuyButtons : EntitySelector

    /**
     * 选择己方手牌中能够给予随从属性值的酒馆法术。
     */
    data object TavernStatSpellsInHand : EntitySelector

    /**
     * 选择己方战队和当前酒馆中具备金色形态的普通随从。
     */
    data object TavernMinionsWithGoldenForm : EntitySelector
    /**
     * 从候选中选择剩余生命值最高的一个随从，并列时随机选择。
     */
    data class HighestHealth(
        /**
         * 参与生命值比较的随从。
         */
        val candidates: EntitySelector,
    ) : EntitySelector
    /**
     * 选择指定阵营的英雄和随从。构筑战场上处于休眠状态的随从不参与选择。
     */
    data class Characters(
        /**
         * 角色所属阵营。
         */
        val side: SideEnum = SideEnum.ANY,
    ) : EntitySelector

    /**
     * 选择中心两侧紧邻的战场随从；地标占据位置并阻隔相邻关系。
     * 中心必须仍在战场，离场实体的历史相邻关系不由该选择器推断。
     */
    data class Adjacent(
        /**
         * 相邻关系的中心实体选择器。
         */
        val center: EntitySelector = Self,
        /**
         * 包含中心随从时，按战场从左至右返回中心及其两侧随从。
         */
        val includeCenter: Boolean = false,
    ) : EntitySelector
    /**
     * 选择中心实体同侧战场上指定相对位置的随从，按站位从左至右返回。
     * 地标占据一个位置。超出战场边界的位置没有目标。
     */
    data class RelativePositions(
        /**
         * 作为位置起点的在场随从或地标。
         */
        val center: EntitySelector,
        /**
         * 相对位置范围，负数向左、正数向右，零为中心位置。
         */
        val offsets: IntRange,
    ) : EntitySelector
    /**
     * 按区域位置选择同一玩家同一区域内最左或最右的候选。空区域没有目标。
     */
    data class Edge(
        /**
         * 已按所属方、区域及卡牌条件筛选的候选。
         */
        val candidates: EntitySelector,
        /**
         * 为 true 时选择最右边，否则选择最左边。
         */
        val rightmost: Boolean,
    ) : EntitySelector
    /**
     * 选择指定区域中的实体。
     */
    data class InZone(
        /**
         * 区域的协议名称。
         */
        val zone: String,
        /**
         * 实体所属阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : EntitySelector
    /**
     * 从候选中保留符合条件的实体。
     */
    data class Filtered(
        /**
         * 待筛选的候选实体。
         */
        val candidates: EntitySelector,
        /**
         * 候选实体需要满足的条件。
         */
        val condition: RuleCondition,
    ) : EntitySelector
    /**
     * 在当前来源的上下文中判断条件。条件满足时返回候选，否则返回空列表。
     */
    data class Conditional(
        /**
         * 选择候选前需要满足的条件，其中 [Self] 指向当前来源。
         */
        val condition: RuleCondition,
        /**
         * 条件满足时使用的选择器。
         */
        val candidates: EntitySelector,
    ) : EntitySelector
    /**
     * 从候选中排除指定实体。
     */
    data class Except(
        /**
         * 待筛选的候选实体。
         */
        val candidates: EntitySelector,
        /**
         * 需要排除的实体。
         */
        val excluded: EntitySelector,
    ) : EntitySelector
    /**
     * 从候选中随机选择实体。
     */
    data class Random(
        /**
         * 随机选择的候选实体。
         */
        val candidates: EntitySelector,
        /**
         * 选择数量。
         */
        val count: Int = 1,
        /**
         * 是否禁止重复选择同一实体。
         */
        val distinct: Boolean = true,
    ) : EntitySelector
    data object EventTarget : EntitySelector
    data object EventSource : EntitySelector

    /**
     * 在打出法术的 CARD_PLAYED 和 CARD_RESOLVED 事件中选取其主目标，无目标时选取结果为空。
     */
    data object SpellTarget : EntitySelector
}

/**
 * 模拟动作或能力需要提供的目标声明。
 */
data class TargetSpec(
    /**
     * 目标槽名称。
     */
    val key: String,
    /**
     * 可选目标的选择器。
     */
    val candidates: EntitySelector,
    /**
     * 最少选择数量。
     */
    val minCount: Int = 1,
    /**
     * 最多选择数量。
     */
    val maxCount: Int = 1,
    /**
     * 没有候选时是否允许不选择目标。
     */
    val optionalWhenNoCandidates: Boolean = false,
    /**
     * 可用目标不足最少数量时选择所有可用目标。
     */
    val allowFewerWhenInsufficient: Boolean,
) {
    /**
     * 声明具有固定最少与最多数量的目标槽。
     */
    constructor(key: String, candidates: EntitySelector, minCount: Int = 1, maxCount: Int = 1,
                optionalWhenNoCandidates: Boolean = false) :
        this(key, candidates, minCount, maxCount, optionalWhenNoCandidates, false)

    /**
     * 复制目标声明并保留候选不足时的选择方式。
     */
    fun copy(key: String = this.key, candidates: EntitySelector = this.candidates, minCount: Int = this.minCount,
             maxCount: Int = this.maxCount, optionalWhenNoCandidates: Boolean = this.optionalWhenNoCandidates): TargetSpec =
        TargetSpec(key, candidates, minCount, maxCount, optionalWhenNoCandidates, allowFewerWhenInsufficient)

    /**
     * 按当前可用目标数量计算实际最少选择数。
     */
    fun minimumFor(available: Int): Int = when {
        allowFewerWhenInsufficient -> minOf(available, minCount)
        available == 0 && optionalWhenNoCandidates -> 0
        else -> minCount
    }
}

/** 数值表达式由引擎按当前效果上下文求值。 */
sealed interface IntValue {
    /**
     * 读取触发本次能力的事件数值。例如伤害事件提供实际造成的伤害量。
     * 只能用于携带数值的事件触发能力。
     */
    data object EventAmount : IntValue

    /**
     * 读取最近一层 [Effect.SpendAllMana] 为当前效果程序实际消耗的法力值。
     */
    data object SpentMana : IntValue

    /**
     * 读取构筑对局中能力控制者的可用法力值。选择动作目标时先扣除该动作将支付的法力费用。
     * 免费施放和已经支付费用的效果结算直接读取当前可用法力值。
     */
    data object ManaAfterActionCost : IntValue

    /**
     * 读取事件目标在事件发生时留下的整数标签。适用于保留离场前状态的出售、死亡等事件。
     */
    data class LastKnownTargetTag(
        /**
         * 目标在事件快照中的协议标签名称。
         */
        val name: String,
    ) : IntValue

    /**
     * 读取当前能力控制者在招募阶段的酒馆等级。
     */
    data object CurrentTavernTier : IntValue

    /**
     * 当前招募玩家战场上随从具有的不同额外关键词数量。嘲讽、圣盾、复生、坚韧、风怒和烈毒各计一次。
     */
    data object WarbandBonusKeywordCount : IntValue

    /**
     * 当前星元自动机因同一玩家在本局召唤的其他星元自动机所获得的光环层数。
     */
    data object OtherAutomatonsSummoned : IntValue

    /**
     * 当前招募玩家仍可花费的铸币数量，包含临时铸币。
     */
    data object AvailableTavernGold : IntValue

    /**
     * 友方随从亡语的召唤插入索引。死亡时使用离场位置，主动触发时使用来源右侧，索引从 0 开始。
     */
    data object DeathrattleSummonPosition : IntValue

    /**
     * 使用固定整数值。
     */
    data class Constant(
        /**
         * 表达式的整数值。
         */
        val value: Int,
    ) : IntValue

    /** 当前能力实例的已声明记忆；未恢复的观测值需要信息输入。 */
    data class Memory(
        /**
         * 记忆名称。
         */
        val key: String,
    ) : IntValue
    /**
     * 读取实体的整数协议标签。
     */
    data class Tag(
        /**
         * 需要读取标签的实体。
         */
        val target: EntitySelector,
        /**
         * 协议标签名称。
         */
        val name: String,
    ) : IntValue
    /**
     * 计算所选实体的数量。
     */
    data class Count(
        /**
         * 需要计数的实体。
         */
        val targets: EntitySelector,
    ) : IntValue
    /**
     * 计算两个整数表达式之和。
     */
    data class Add(
        /**
         * 相加的左侧表达式。
         */
        val left: IntValue,
        /**
         * 相加的右侧表达式。
         */
        val right: IntValue,
    ) : IntValue
    /**
     * 计算整数表达式除以正整数的余数。
     */
    data class Remainder(
        /**
         * 被除数表达式。
         */
        val value: IntValue,
        /**
         * 正整数除数。
         */
        val divisor: Int,
    ) : IntValue {
        init { require(divisor > 0) }
    }
    /**
     * 计算两个整数表达式之积。
     */
    data class Multiply(
        /**
         * 相乘的左侧表达式。
         */
        val left: IntValue,
        /**
         * 相乘的右侧表达式。
         */
        val right: IntValue,
    ) : IntValue
}

/**
 * 在模拟结算时求值的规则条件。
 */
sealed interface RuleCondition {
    data object Always : RuleCondition
    /**
     * 判断能力控制者当前牌库中是否没有随从。已知有随从即可否决，牌库资料不足时请求确认。
     */
    data object NoMinionsInDeck : RuleCondition
    /**
     * 判断是否处于能力控制者的回合。
     */
    data class ControllerTurn(
        /**
         * 是否要求处于控制者的回合。
         */
        val ownTurn: Boolean = true,
    ) : RuleCondition
    /**
     * 检查能力控制者的英雄在本回合是否有过护甲变化。
     */
    data class ArmorChangedThisTurn(
        /**
         * 为 true 时只计算护甲增加，否则也计算护甲减少。
         */
        val gainsOnly: Boolean,
    ) : RuleCondition
    /**
     * 判断本次受伤后目标是否仍有剩余生命且没有被标记消灭。只在受伤事件中成立。
     */
    data object EventTargetSurvivedDamage : RuleCondition

    data object SourceIsEventTarget : RuleCondition
    /**
     * 事件由当前能力控制者的玩家实体发出。
     */
    data object ControllerIsEventSource : RuleCondition

    /**
     * 事件目标在事件发生时属于能力控制者。目标随后离场时使用事件保存的归属。
     */
    data object EventTargetIsFriendly : RuleCondition

    /**
     * 事件中的施法者由当前能力的控制者操控，且施法目标为能力持有者。
     */
    data object FriendlySpellCastOnSelf : RuleCondition
    /**
     * 本次由控制者打出的牌具有酒馆等级，且不超过指定等级。
     * @property tier 可触发的最高酒馆等级。
     */
    data class FriendlyCardPlayedAtMostTier(val tier: IntValue) : RuleCondition
    /**
     * 本次由控制者打出的是另一张随从牌，按出牌事件中的原始身份判断。
     */
    data object AnotherFriendlyMinionPlayed : RuleCondition

    /**
     * 死亡事件中的随从属于能力控制者，且离场时拥有有效亡语。
     */
    data object FriendlyDeathrattleMinionDied : RuleCondition

    /**
     * 检查因满场而无法进入战场的随从的种族。
     * @property race 卡文要求的种族。
     */
    data class ExcessSummonHasRace(val race: CardRaceEnum) : RuleCondition
    /**
     * 事件为酒馆法术的施放或结算完成。购买的酒馆法术进入手牌后仍属于此类。
     */
    data object EventIsTavernSpell : RuleCondition
    /**
     * 限定能力在其控制者的酒馆招募阶段生效。
     */
    data object InFriendlyRecruit : RuleCondition
    data object SourceIsEventSource : RuleCondition
    /**
     * 进击随从宣告攻击，或其进击能力被另一项效果触发。
     */
    data object Rally : RuleCondition
    /**
     * 判断所选实体是否在场。
     */
    data class InPlay(
        /**
         * 需要检查区域的实体。
         */
        val target: EntitySelector,
        /**
         * 为 true 时，实体还须有剩余生命，且未被当前结算标记为消灭。
         */
        val requireAlive: Boolean = false,
    ) : RuleCondition
    /**
     * 判断所选实体的协议标签是否匹配。
     */
    data class HasTag(
        /**
         * 需要检查标签的实体。
         */
        val target: EntitySelector,
        /**
         * 协议标签名称。
         */
        val tag: String,
        /**
         * 需要匹配的标签值。
         */
        val value: String,
    ) : RuleCondition

    /**
     * 判断选择范围内是否存在具有指定卡号的实体。
     */
    data class CardIs(
        /**
         * 需要核对身份的实体。
         */
        val target: EntitySelector,
        /**
         * 需要匹配的卡号。
         */
        val cardId: CardId,
    ) : RuleCondition

    /**
     * 查询随从的当前种族；未观测完整种族时由结算器请求信息。
     */
    data class HasRace(
        /**
         * 需要检查种族的随从。
         */
        val target: EntitySelector,
        /**
         * 需要匹配的种族。
         */
        val race: CardRaceEnum,
    ) : RuleCondition
    /**
     * 判断所选随从是否没有任何随从种族，完整种族未知时请求信息。
     */
    data class HasNoRace(
        /**
         * 需要检查种族的随从。
         */
        val target: EntitySelector,
    ) : RuleCondition
    /**
     * 比较两个整数表达式是否严格大于。
     */
    data class GreaterThan(
        /**
         * 比较的左侧表达式。
         */
        val left: IntValue,
        /**
         * 比较的右侧表达式。
         */
        val right: IntValue,
    ) : RuleCondition
    /**
     * 比较两个整数表达式是否严格小于。
     */
    data class LessThan(
        /**
         * 比较的左侧表达式。
         */
        val left: IntValue,
        /**
         * 比较的右侧表达式。
         */
        val right: IntValue,
    ) : RuleCondition
    /**
     * 对条件结果取反。
     */
    data class Not(
        /**
         * 需要取反的条件。
         */
        val condition: RuleCondition,
    ) : RuleCondition
    /**
     * 所有子条件均满足时成立。
     */
    class All(conditions: List<RuleCondition>) : RuleCondition {
        /**
         * 必须全部满足的子条件。
         */
        val conditions = frozenList(conditions)
    }
}

/**
 * 效果程序只描述语义，由结算器统一处理费用、伤害、事件和死亡。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class EffectProgram(effects: List<Effect>) {
    /**
     * 按声明顺序结算的效果。
     */
    val effects = frozenList(effects)

    companion object {
        /**
         * 不包含效果的程序。
         */
        val EMPTY = EffectProgram(emptyList())
    }
}

/**
 * 模拟伤害的来源类别。
 */
enum class DamageKindEnum {
    ABILITY, SPELL, COMBAT,
    /**
     * 英雄技能直接造成的伤害，计入该玩家的英雄技能伤害加成。
     */
    HERO_POWER,
}
/**
 * 复制基础卡牌或当前实体。
 */
enum class CopyKindEnum { BASE_CARD, CURRENT_ENTITY }
/**
 * 按类型抽牌时支持的卡牌类别。
 */
enum class DrawCardTypeEnum { MINION, SPELL, WEAPON }

/**
 * 使用本次疲劳值结算的卡牌效果。护甲、免疫和伤害替换不改变所用数值。
 */
sealed interface FatigueReward {
    /**
     * 来源随从获得等量的攻击力和生命值。
     */
    data object GainStats : FatigueReward

    /**
     * 对所有敌人造成以疲劳值为基础的法术伤害。
     */
    data object DamageEnemies : FatigueReward

    /**
     * 为控制者召唤与疲劳值等量的随从。
     */
    data class Summon(
        /**
         * 每次召唤的随从卡号。
         */
        val minionId: CardId,
    ) : FatigueReward
}

/**
 * 筛选抽牌时比较符合条件的牌在牌库中的当前法力值消耗。
 */
enum class DrawCostRankEnum {
    /**
     * 仅保留费用最低的实体。
     */
    LOWEST,
    /**
     * 仅保留费用最高的实体。
     */
    HIGHEST,
}

/**
 * 摧毁武器后按摧毁前属性结算的效果。
 */
enum class WeaponDestructionRewardEnum {
    /**
     * 为能力控制者的英雄获得等同于武器攻击力的护甲。
     */
    ARMOR_FROM_ATTACK,

    /**
     * 能力控制者抽取等同于武器剩余耐久度的牌。
     */
    DRAW_FROM_DURABILITY,
}

/**
 * 可由模拟结算器执行的效果声明。
 */
sealed interface Effect {
    /**
     * 记录来源的第一个酒馆脚本参数提升后实际显示的数值。
     */
    data object ImproveTavernCounter : Effect

    /**
     * 将卡库中指定的英雄技能置入己方酒馆英雄的第二技能槽。
     * @property cardId 酒馆英雄技能的卡牌编号。
     */
    data class SetSecondTavernPower(val cardId: CardId) : Effect

    /**
     * 投一枚六面骰，获得相应铸币，并使该英雄技能进入等长冷却。
     */
    data object RollTavernGoldDie : Effect

    /**
     * 招募回合开始时检查好运当投的冷却，并在到期时复原英雄技能。
     */
    data object RestoreTavernGoldDie : Effect

    /**
     * 为己方下一次时空扭曲增加一枚时光标记。
     */
    data object InvestNextChronum : Effect

    /**
     * 在指定招募回合等待客户端公布英雄技能提供的大型饰品或时空商店。
     * @property turn 从 1 开始的己方招募回合数。
     * @property trinkets 为 true 时购买大型饰品，为 false 时访问大型时空扭曲。
     */
    data class OpenTavernPowerShop(val turn: Int, val trinkets: Boolean) : Effect
    /**
     * 随机施放一个酒馆法术，尽可能使用指定随从作为目标。
     * @property preferredTarget 提供原始目标的选择器。
     */
    data class CastRandomTavernSpell(val preferredTarget: EntitySelector) : Effect

    /**
     * 设置能力实例的整数记忆。
     */
    data class SetMemory(
        /**
         * 记忆名称。
         */
        val key: String,
        /**
         * 需要写入的整数表达式。
         */
        val value: IntValue,
    ) : Effect
    /**
     * 增加能力实例的整数记忆。
     */
    data class IncrementMemory(
        /**
         * 记忆名称。
         */
        val key: String,
        /**
         * 增加量的整数表达式。
         */
        val amount: IntValue = IntValue.Constant(1),
    ) : Effect
    /**
     * 对所选实体造成伤害。
     */
    data class Damage(
        /**
         * 接受伤害的实体。
         */
        val targets: EntitySelector,
        /**
         * 伤害量的整数表达式。
         */
        val amount: IntValue,
        /**
         * 伤害的来源类别。
         */
        val kind: DamageKindEnum = DamageKindEnum.ABILITY,
        /**
         * 是否将目标伤害作为同一批次结算。
         */
        val simultaneous: Boolean = false
    ) : Effect {
        constructor(
            targets: EntitySelector,
            amount: Int,
            kind: DamageKindEnum = DamageKindEnum.ABILITY,
            simultaneous: Boolean = false
        ) :
                this(targets, IntValue.Constant(amount), kind, simultaneous)
    }
    /**
     * 在同一批次内按声明顺序造成伤害。所有目标和伤害量均在首项伤害前确定，
     * 各项之间不处理死亡或触发；批次内每项的所有目标均同时受伤。
     */
    class DamageBatch(hits: List<Damage>) : Effect {
        /**
         * 按实际施加顺序排列的伤害项，每项保留自己的目标、伤害量和来源类别。
         */
        val hits = frozenList(hits)
    }
    /**
     * 对每个目标独立等概率抽取伤害值。多目标在开始时确定，按入场顺序逐个处理伤害和受伤触发。
     */
    data class DamageRange(
        /**
         * 接受区间伤害的角色。
         */
        val targets: EntitySelector,
        /**
         * 可抽取的最小基础伤害。
         */
        val minimum: Int,
        /**
         * 可抽取的最大基础伤害，包含该值。
         */
        val maximum: Int,
        /**
         * 法术伤害按通常的法术伤害加成结算。
         */
        val kind: DamageKindEnum = DamageKindEnum.ABILITY,
    ) : Effect {
        init {
            require(minimum >= 0 && minimum <= maximum)
        }
    }
    /**
     * 为目标恢复生命。
     */
    data class Heal(
        /**
         * 接受治疗的实体。
         */
        val targets: EntitySelector,
        /**
         * 治疗量的整数表达式。
         */
        val amount: IntValue,
    ) : Effect {
        constructor(targets: EntitySelector, amount: Int) : this(targets, IntValue.Constant(amount))
    }
    /**
     * 回溯当前 DAMAGED 事件对己方招募英雄造成的护甲和生命值损失。
     * 同一事件只能回溯一次。回溯不触发治疗或获得护甲事件。
     */
    data object RewindHeroDamage : Effect

    /**
     * 根据本次酒馆事件推进来源随从卡面上的使命，在首次达成条件时结算其奖励。
     */
    data object AdvanceTavernMission : Effect

    /**
     * 从本局可生成的恶魔中获取一张金色随从，首次打出时可以领取三连奖励。
     */
    data object GainGoldenTavernDemon : Effect

    /**
     * 复原能力来源在本次招募中已用过的发动次数。
     */
    data object RefreshMinionActivation : Effect

    /**
     * 在回合结束增益结算后，记录虚空幼龙牌面上提升后的攻血数值。
     */
    data object ImproveDragonStatReward : Effect

    /**
     * 以当前招募玩家为回合所有者，依次触发其友方的回合结束效果。
     */
    data object TriggerFriendlyTurnEnd : Effect

    /**
     * 让所选随从在己方每个回合结束时获得本次施法确定的属性。
     */
    data class GrantTurnEndStats(
        /**
         * 获得回合结束效果的随从。
         */
        val targets: EntitySelector,
        /**
         * 每回合增加的攻击力，按施法来源读取。
         */
        val attack: IntValue,
        /**
         * 每回合增加的生命值，按施法来源读取。
         */
        val health: IntValue,
    ) : Effect

    /**
     * 在随从获得攻击力后，按卡面观测值永久提升其亡语的生命值增益。
     */
    data object ImproveDeathrattleHealth : Effect

    /**
     * 在接下来的刷新中安排恶魔饲料。
     * @property refreshes 刷新次数，取一至三次。
     * @property count 每次刷新添加的饲料数。
     */
    data class ScheduleDemonFodder(val refreshes: Int, val count: Int) : Effect {
        init { require(refreshes in 1..3 && count > 0) }
    }

    /**
     * 吞食选中的酒馆随从并继承其额外关键词。
     * @property target 待吞食的酒馆随从。
     * @property multiplier 获得该随从属性值的倍数。
     */
    data class ConsumeChosenTavernMinion(val target: EntitySelector, val multiplier: Int) : Effect {
        init { require(multiplier > 0) }
    }

    /**
     * 吞食另一个己方战队随从，获得其属性及铸币。
     * @property target 被吞食的战队随从。
     * @property multiplier 获取其当前攻击力和剩余生命值的倍数。
     * @property gold 吞食后获得的铸币。
     */
    data class ConsumeFriendlyMinion(val target: EntitySelector, val multiplier: Int, val gold: Int) : Effect {
        init { require(multiplier > 0 && gold >= 0) }
    }

    /**
     * 将当前酒馆中的每个随从分别强化至自身属性的指定倍数。
     * @property multiplier 强化后属性值的倍数。
     */
    data class MultiplyTavernMinionStats(val multiplier: Int) : Effect {
        init { require(multiplier >= 1) }
    }

    /**
     * 按本次花费的铸币推进来源的剩余计数，每达到一次间隔就执行一次奖励。
     */
    data class TavernGoldMilestone(
        /**
         * 每次奖励需要的铸币数。
         */
        val interval: Int,
        /**
         * 达到间隔时执行的奖励。
         */
        val reward: EffectProgram,
    ) : Effect

    /**
     * 使目标随机获得指定数量的尚未持有的额外关键词。
     */
    data class GainTavernBonusKeywords(
        /**
         * 每个目标可以获得的不同关键词数。
         */
        val count: Int,
        /**
         * 分别获得随机关键词的随从。
         */
        val targets: EntitySelector = EntitySelector.Self,
        /**
         * 关键词的有效期，默认持续到下一轮招募。
         */
        val duration: EffectDurationEnum = EffectDurationEnum.UNTIL_NEXT_RECRUIT,
    ) : Effect

    /**
     * 设置来源随从卡面显示的第一项酒馆计数。
     */
    data class SetTavernCounter(
        /**
         * 要写入的剩余次数。
         */
        val amount: IntValue,
    ) : Effect

    /**
     * 获取同时视为酒馆法术的鲜血宝石。
     * @property count 生成到手牌中的宝石数量。
     */
    data class GainTavernSpellGems(val count: Int) : Effect

    /**
     * 为控制者当前及以后获得的指定种族随从提供整局属性光环，涵盖战场、手牌、牌库与酒馆。
     * @property race 接受光环的种族。
     * @property attack 每个随从增加的攻击力。
     * @property health 每个随从增加的生命值。
     */
    data class IncreaseTavernTribeStats(val race: CardRaceEnum, val attack: IntValue, val health: IntValue) : Effect

    /**
     * 复制并施放手牌最左侧的酒馆法术，法术允许时优先以能力来源为目标。
     */
    data object CastLeftmostTavernSpellCopy : Effect

    /**
     * 将已绑定的己方战场随从变为金色。
     * @property targets 待转换的随从。
     */
    data class MakeTavernMinionsGolden(val targets: EntitySelector) : Effect

    /**
     * 依次触发亡语来源原位置两侧随从的战吼。
     */
    data object TriggerAdjacentBattlecries : Effect

    /**
     * 主动触发所选随从的亡语和进击。
     * @property target 刚打出且在战场的随从。
     */
    data class TriggerDeathrattleAndRally(val target: EntitySelector) : Effect

    /**
     * 发现一个亡语随从并复制其印刷亡语，持续至下一轮招募。
     */
    data object DiscoverAndCopyDeathrattle : Effect

    /**
     * 发现一张酒馆法术，将其以及学会该法术的随从加入手牌。
     * @property apprenticeCardId 能够在战吼中施放所学法术的随从卡号。
     */
    data class DiscoverAndTeachTavernSpell(val apprenticeCardId: CardId) : Effect

    /**
     * 施放来源随从所学的酒馆法术，其第一项脚本参数保存法术的数据库编号。
     */
    data object CastLearnedTavernSpell : Effect

    /**
     * 在亡语位置召唤一只随本局已施放酒馆法术而成长的随从，使用来源卡面显示的攻击力和生命值。
     * @property cardId 召唤的衍生随从。
     * @property sourceCardId 提供成长数值的原始随从卡号。
     */
    data class SummonWithTavernSpellGrowth(val cardId: CardId, val sourceCardId: CardId) : Effect

    /**
     * 使己方手牌中的目标随从获得来源卡面显示的属性值，随本回合施放的酒馆法术成长。
     * @property target 承受战吼增益的手牌。
     * @property sourceCardId 提供成长数值的原始随从卡号。
     */
    data class BuffWithTurnSpellGrowth(val target: EntitySelector, val sourceCardId: CardId) : Effect

    /**
     * 从实际展示的随从中猜测下一位对手上场战斗的成员，猜中后获得复制。空战队选项奖励小袋钱币。
     * @property copies 猜中随从时获得的复制数量。
     */
    data class GuessOpponentMinion(val copies: Int) : Effect

    /**
     * 提高所选酒馆法术本身给予随从的属性值。
     * @property target 己方手牌中的法术。
     * @property attack 本张法术的额外攻击力。
     * @property health 本张法术的额外生命值。
     */
    data class ImproveTavernSpell(val target: EntitySelector, val attack: IntValue, val health: IntValue) : Effect

    /**
     * 为控制者接下来购买的战吼随从附加折扣，购买其他商品保留次数。
     * @property amount 每次购买扣减的费用。
     * @property uses 此次折扣覆盖的战吼随从购买次数。
     */
    data class GrantTavernBattlecryDiscount(val amount: IntValue, val uses: Int) : Effect {
        init { require(uses > 0) }
    }

    /**
     * 购买随从后提升来源英雄技能的发现等级，己方回合开始时恢复印刷等级。
     */
    data object UpdatePurchaseDiscoverTier : Effect

    /**
     * 钩牙在己方发现完成后，按当前显示的属性加成强化其他海盗。
     */
    data object BuffPiratesAfterDiscovery : Effect

    /**
     * 随机获得一张属于战队中最多种族的酒馆随从。并列的种族均可匹配。
     */
    data object GainMajorityTavernMinion : Effect

    /**
     * 提前打开手中的上锁宝箱。没有宝箱时，爆破手将一张新宝箱置入手牌。
     */
    data class AdvanceLockbox(
        /**
         * 已有宝箱的剩余回合减少量。
         */
        val turns: IntValue,
    ) : Effect

    /**
     * 发现指定等级的金色随从。选中的金色形态进入手牌。
     */
    data class DiscoverGoldenTavernMinion(
        /**
         * 候选随从的确切等级。
         */
        val tier: IntValue,
    ) : Effect

    /**
     * 降低货架上商品的实际购买费用。
     */
    data class DiscountTavernGoods(
        /**
         * 每件商品减少的铸币数量。
         */
        val amount: IntValue,
        /**
         * 均匀随机选取的不同商品数。为空时作用于全部商品。
         */
        val count: Int? = null,
    ) : Effect {
        init { require(count == null || count > 0) }
    }
    /**
     * 将目标恢复至满血。
     */
    data class HealFully(
        /**
         * 接受治疗的实体。
         */
        val targets: EntitySelector,
    ) : Effect
    /**
     * 为目标增加护甲。
     */
    data class GainArmor(
        /**
         * 获得护甲的实体。
         */
        val targets: EntitySelector,
        /**
         * 护甲增加量的整数表达式。
         */
        val amount: IntValue,
    ) : Effect {
        constructor(targets: EntitySelector, amount: Int) : this(targets, IntValue.Constant(amount))
    }
    /**
     * 将指定阵营英雄的护甲设为指定值。护甲增加时以实际增量触发获得护甲事件。
     */
    data class SetArmor(
        /**
         * 结算后的非负护甲值。
         */
        val amount: Int,
        /**
         * 英雄相对于能力控制者的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        init {
            require(amount >= 0)
            require(side != SideEnum.ANY) { "设置护甲需要指定单方英雄" }
        }
    }
    /**
     * 对目标随从造成群体法术伤害或摧毁它们，并按该效果直接消灭的数量使己方英雄获得护甲。
     */
    data class ArmorForKills(
        /**
         * 本次结算的战场随从集合。
         */
        val targets: EntitySelector,
        /**
         * 群体法术的基础伤害，直接摧毁随从时为空。
         */
        val damage: IntValue?,
        /**
         * 每消灭一个随从获得的护甲值。
         */
        val armorPerMinion: Int,
    ) : Effect {
        init { require(armorPerMinion >= 0) }
    }
    /**
     * 消耗能力控制者英雄的护甲，按所消耗的点数对选中角色同时造成法术伤害。
     */
    data class SpendArmorForDamage(
        /**
         * 在护甲消耗后受伤的角色。
         */
        val targets: EntitySelector,
        /**
         * 每次所需的护甲点数。为空时消耗全部护甲，指定数值时护甲不足会跳过该次效果。
         */
        val armorCost: Int? = null,
        /**
         * 每点护甲造成的基础法术伤害。
         */
        val damagePerArmor: Int = 1,
    ) : Effect {
        init {
            require(armorCost == null || armorCost > 0)
            require(damagePerArmor >= 0)
        }
    }
    /**
     * 将能力控制者英雄超过保留值的当前生命转化为等量护甲。转化不造成伤害。
     */
    data class ConvertHealthToArmor(
        /**
         * 转化后至少保留的当前生命值。英雄当前生命不足时跳过转化。
         */
        val healthToKeep: Int,
        /**
         * 最多转化的生命值。为空时转化全部超过保留值的生命。
         */
        val maximumAmount: Int? = null,
    ) : Effect {
        init {
            require(healthToKeep > 0)
            require(maximumAmount == null || maximumAmount > 0)
        }
    }
    /**
     * 在己方招募阶段刷新酒馆，为本次额外上架的酒馆法术降低购买价格。保留玩家的免费刷新次数。
     */
    data class RefreshTavern(
        /**
         * 常规商品以外的酒馆法术张数，受货架容量和剩余库存限制。
         */
        val extraSpells: Int,
        /**
         * 每张额外酒馆法术少消耗的铸币数，购买价格最低为零。
         */
        val discount: Int,
        /**
         * 指定时，额外法术为不占用共享池的悬赏令，使用此购买费用。
         */
        val bountyCost: Int? = null,
    ) : Effect {
        init { require(extraSpells >= 0 && discount >= 0 && (bountyCost == null || bountyCost >= 0 && discount == 0)) }
    }
    /**
     * 为己方招募玩家累加免费刷新次数，每次手动刷新消耗一次。
     */
    data class GainFreeRefreshes(
        /**
         * 结算时获得的免费刷新次数。
         */
        val count: IntValue,
    ) : Effect
    /**
     * 在酒馆招募阶段为来源的控制者获得铸币，最多达到该玩家的金币上限。
     */
    data class GainGold(
        /**
         * 在效果结算时求值的铸币数量。
         */
        val amount: IntValue,
        /**
         * 延后几个己方招募回合发放。0 表示立即获得；数量在安排奖励时确定。
         */
        val afterRecruits: Int = 0,
    ) : Effect {
        init { require(afterRecruits >= 0) }

        /**
         * 获取固定数量的铸币。
         */
        constructor(amount: Int) : this(IntValue.Constant(amount)) {
            require(amount >= 0)
        }
    }
    /**
     * 提高招募方每回合的铸币收入上限，保持当前仍可花费的铸币数量。
     */
    data class RaiseTavernGoldCap(
        /**
         * 结算时增加的非负铸币数量。
         */
        val amount: IntValue,
    ) : Effect
    /**
     * 在本局酒馆对战中提高己方鲜血宝石的加成。已在手牌和之后获得的宝石均生效。
     */
    data class IncreaseBloodGems(
        /**
         * 每张宝石额外给予的攻击力增量。
         */
        val attack: IntValue,
        /**
         * 每张宝石额外给予的生命值增量。
         */
        val health: IntValue,
    ) : Effect
    /**
     * 在本局招募中提高酒馆当前与后续上架随从的属性。随从离开酒馆时保留所得加成。
     */
    data class IncreaseTavernMinionStats(
        /**
         * 受益随从的种族，为空时包含所有随从。
         */
        val race: CardRaceEnum?,
        /**
         * 本次增加的攻击力，须为非负数。
         */
        val attack: IntValue,
        /**
         * 本次增加的生命值，须为非负数。
         */
        val health: IntValue,
    ) : Effect
    /**
     * 在本局招募阶段提高己方酒馆法术给予随从的攻血。
     */
    data class IncreaseTavernSpellStats(
        /**
         * 每次属性增益增加的攻击力。
         */
        val attack: IntValue,
        /**
         * 每次属性增益增加的生命值。
         */
        val health: IntValue,
    ) : Effect
    /**
     * 对选中的战场随从各使用指定数量的普通鲜血宝石。每张独立结算，采用招募方当前的宝石加成。
     */
    data class PlayBloodGems(
        /**
         * 接受宝石的随从，在第一次使用前选定。
         */
        val targets: EntitySelector,
        /**
         * 每个随从接受的宝石数，在选定随从前求值。
         */
        val count: IntValue,
    ) : Effect
    /**
     * 为指定一方获得临时法力。
     */
    data class GainTemporaryMana(
        /**
         * 临时法力数量的整数表达式。
         */
        val amount: IntValue,
        /**
         * 获得临时法力的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        constructor(amount: Int, side: SideEnum = SideEnum.FRIENDLY) : this(IntValue.Constant(amount), side)
    }
    /**
     * 增加永久法力水晶；空水晶本回合不可使用，满水晶超出玩家法力上限时复原已使用水晶。
     */
    data class GainMana(
        /**
         * 水晶数量的整数表达式。
         */
        val amount: IntValue,
        /**
         * 是否获得空水晶。
         */
        val empty: Boolean = false,
        /**
         * 获得水晶的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        constructor(amount: Int, empty: Boolean = false, side: SideEnum = SideEnum.FRIENDLY) : this(IntValue.Constant(amount), empty, side)
    }
    /**
     * 复原已使用的法力水晶，不解除过载；amount 为 null 时复原全部。
     */
    data class RefreshMana(
        /**
         * 复原数量；null 表示全部。
         */
        val amount: IntValue? = null,
        /**
         * 复原水晶的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        constructor(amount: Int, side: SideEnum = SideEnum.FRIENDLY) : this(IntValue.Constant(amount), side)
    }
    /**
     * 从玩家牌库中等权抽取指定类型的牌；没有匹配牌时不触发疲劳。
     */
    data class DrawType(
        /**
         * 需要抽取的卡牌类型。
         */
        val cardType: DrawCardTypeEnum,
        /**
         * 抽牌数量。
         */
        val count: Int = 1,
        /**
         * 抽牌的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        init {
            require(count >= 0) { "抽牌数量不能为负数" }
            require(side != SideEnum.ANY) { "抽牌需要指定所属方" }
        }
    }

    /**
     * 在招募阶段为控制者生成一张塑造法术。手牌满时等到有空位再发放。
     */
    data class GainSpellcraft(
        /**
         * 本次发放的塑造法术卡号，普通和金色随从各自使用其关联卡牌。
         */
        val cardId: CardId,
        /**
         * 为 true 时，法术取得本次发放时来源的奖励等级。
         */
        val copyTier: Boolean = false,
    ) : Effect
    /**
     * 将来源的塑造法术奖励等级提高一级，最高为本局允许的酒馆等级。
     */
    data object UpgradeSpellcraftTier : Effect

    /**
     * 将来源随从的休眠倒计时减少一个己方回合。计时归零时唤醒，并按当回合入场限制判断能否攻击。
     */
    data object AdvanceDormancy : Effect

    /**
     * 提高控制者神明的攻击力和生命值，战斗中获得的数值带入后续招募。
     * @param attack 增加的攻击力。
     * @param health 增加的生命值。
     */
    data class BuffTavernDeity(val attack: IntValue, val health: IntValue) : Effect

    /**
     * 弃掉选中的手牌及两侧相邻手牌，每弃掉一张获得指定铸币。
     * @param center 本次弃牌的中心手牌。
     * @param goldPerCard 每张弃牌提供的铸币。
     */
    data class DiscardHandNeighbors(val center: EntitySelector, val goldPerCard: Int) : Effect

    /**
     * 弃掉结算开始时的所有手牌，每弃掉一张使友方战场随从获得指定属性。
     * @param attack 每张弃牌提供的攻击力。
     * @param health 每张弃牌提供的生命值。
     */
    data class DiscardHandForStats(val attack: IntValue, val health: IntValue) : Effect

    /**
     * 按站位从左向右给指定数量的友方畸变怪赋予复生。
     * @param count 接受复生的最大随从数。
     * @param duration 复生附魔的持续时间。
     */
    data class RebornLeftmostAberrations(val count: Int, val duration: EffectDurationEnum) : Effect

    /**
     * 获得本次弃掉的随从牌具有的额外关键词和指定倍数的属性值。
     * @param multiplier 属性值倍数。
     */
    data class GainDiscardedStatsAndKeywords(val multiplier: Int) : Effect

    /**
     * 将本次弃牌前的实体复制到己方手牌。
     */
    data object CopyDiscardedCardToHand : Effect

    /**
     * 按当前成长软泥怪的实际效果强化友方随从和神明，提升后续软泥怪的效果。
     */
    data object GrowOoze : Effect

    /**
     * 获取一组随机酒馆法术，当其中指定数量被施放时弃掉同组的其余手牌。
     * @param count 获取的法术数量。
     * @param casts 触发同组弃牌所需的施放数量。
     */
    data class GainLinkedTavernSpells(val count: Int, val casts: Int) : Effect

    /**
     * 使用弃牌成长后的当前增益。为 true 时强化神明，否则强化本次召唤的畸变怪。
     * @param deity 选择神明作为增益目标。
     */
    data class BuffAfterTavernDiscards(val deity: Boolean) : Effect

    /**
     * 召唤一个随从，在其基础攻击力上增加指定数值。有死亡站位时使用该站位。
     * @param cardId 召唤的随从卡号。
     * @param attack 增加的攻击力。
     */
    data class SummonWithAttack(val cardId: CardId, val attack: IntValue) : Effect


    /**
     * 将唤醒随从的攻击力与剩余生命值按倍数均分给其他友方随从，两种属性的余数独立随机分配。
     */
    data class ShareAwakenedStats(
        /**
         * 待分配的属性倍数。
         */
        val multiplier: Int,
    ) : Effect {
        init { require(multiplier > 0) }
    }

    /**
     * 按本场死亡顺序召唤己方非神明畸变怪，复制其死亡时的攻击力和最大生命值。
     */
    data class SummonFallenAberrations(
        /**
         * 最多召唤的随从数。
         */
        val count: Int,
    ) : Effect {
        init { require(count > 0) }
    }

    /**
     * 令友方神明沉睡，重新等待指定数量的友方非神明畸变怪死亡。
     */
    data class ReturnDeityToSleep(
        /**
         * 再次唤醒前所需的死亡数。
         */
        val deaths: Int,
    ) : Effect {
        init { require(deaths > 0) }
    }
    /**
     * 令目标随从暂时获得攻血，数值按结算前己方整局共施放的法术数成长，持续到下次招募。
     */
    data class BuffPerSpellsCast(
        /**
         * 接受增益的单个随从。
         */
        val targets: EntitySelector,
        /**
         * 每增加一层所需的完整施法次数。
         */
        val interval: Int,
        /**
         * 初始及每层成长分别提供的攻击力和生命值。
         */
        val amount: Int,
    ) : Effect {
        init {
            require(interval > 0 && amount > 0)
        }
    }
    /**
     * 施放深沉蓝调，按本局累计施放次数强化随从至下次招募，并提升己方后续深沉蓝调。
     */
    data class CastDeepBlues(
        /**
         * 接受增益的随从目标。
         */
        val targets: EntitySelector,
        /**
         * 该形态每层提供的攻击力。
         */
        val attack: Int,
        /**
         * 该形态每层提供的生命值。
         */
        val health: Int,
    ) : Effect {
        init {
            require(attack > 0 && health > 0)
        }
    }

    /**
     * 生成指定卡牌的全新实例并置入单方玩家手牌；没有空位时不生成实体。
     */
    data class AddToHand(
        /**
         * 生成卡牌的编号。
         */
        val cardId: CardId,
        /**
         * 生成数量。
         */
        val count: Int = 1,
        /**
         * 接收卡牌的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
        /**
         * 卡牌成功入手后，从手牌触发该随从的战吼。
         */
        val triggerBattlecry: Boolean = false,
    ) : Effect {
        init {
            require(count >= 0) { "生成卡牌数量不能为负数" }
            require(side != SideEnum.ANY) { "生成手牌必须指定单方玩家" }
        }
    }

    /**
     * 生成指定卡牌的全新实例并洗入一方牌库。接受新牌后重新随机排列整个牌库。
     */
    data class ShuffleIntoDeck(
        /**
         * 要生成的卡牌编号。
         */
        val cardId: CardId,
        /**
         * 尝试洗入的张数，最多填满牌库。
         */
        val count: Int = 1,
        /**
         * 接收卡牌的牌库所属方。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        init {
            require(cardId.isNotBlank() && count >= 0 && side != SideEnum.ANY)
        }
    }

    /**
     * 使指定玩家受到下一次疲劳伤害，并递增该玩家的疲劳计数。
     */
    data class Fatigue(
        /**
         * 受到疲劳伤害的玩家。使用 [SideEnum.ANY] 时，每轮双方各受到一次。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
        /**
         * 连续结算的轮数，每轮均使用该玩家当时的疲劳计数。
         */
        val times: Int = 1,
        /**
         * 用本次递增后的疲劳值结算的后续效果。限控制者单次受到疲劳伤害时使用。
         */
        val reward: FatigueReward? = null,
    ) : Effect {
        init {
            require(times > 0) { "疲劳伤害轮数必须为正数" }
            require(reward == null || side == SideEnum.FRIENDLY && times == 1) { "疲劳后续效果需要控制者受到一次疲劳伤害" }
        }
    }

    /**
     * 把选中的一张手牌移入墓地并触发弃牌事件。没有符合条件的手牌时跳过。
     */
    data class Discard(
        /**
         * 选出至多一张待弃手牌。
         */
        val card: EntitySelector,
    ) : Effect

    /**
     * 按指定数量生成控制者最近施放的酒馆法术的基础复制并置入手牌。
     */
    data class CopyLastTavernSpell(
        /**
         * 生成的复制数量。
         */
        val count: IntValue,
    ) : Effect
    /**
     * 从本次构筑发现的候选牌中选择一张并置入控制者手牌。
     */
    class DiscoverCard(
        /**
         * 描述限定的牌型，未限定时为 null。
         */
        val cardType: String?,
        requiredKeywords: Set<String> = emptySet(),
        /**
         * 候选牌的印刷法力值消耗，未限定时为 null。
         */
        val cost: Int? = null,
        /**
         * 随从需具有的种族，含双种族和全部随从类型。
         */
        val race: CardRaceEnum? = null,
        /**
         * 法术需具有的 SPELL_SCHOOL 数值。
         */
        val spellSchool: Int? = null,
        /**
         * 限定的客户端职业编号。多职业候选按 MULTIPLE_CLASSES 位图匹配，单职业候选按 CLASS 匹配。
         */
        val cardClass: Int? = null,
        /**
         * 选中的牌进入手牌后执行的效果，可通过 [DISCOVERED_CARD] 引用该实体。
         */
        val afterDiscover: EffectProgram = EffectProgram.EMPTY,
        fixedPool: Set<CardId>? = null,
        /**
         * 候选须为传说稀有度随从。
         */
        val legendary: Boolean = false,
        /**
         * 候选必须属于至少一个职业，中立牌不能入选。
         */
        val classCardsOnly: Boolean = false,
        /**
         * 候选须属于职业，且不属于当前控制者英雄的职业。
         */
        val otherClass: Boolean = false,
    ) : Effect {
        /**
         * 候选牌的印刷规则必须具有的关键字标签。
         */
        val requiredKeywords: Set<String> = java.util.Collections.unmodifiableSet(requiredKeywords.toSet())
        /**
         * 明确列举且等概率的候选卡号。为 null 时通过对局的发现卡池或实际展示的选项结算。
         */
        val fixedPool: Set<CardId>? = fixedPool?.let { java.util.Collections.unmodifiableSet(it.toSet()) }
        companion object {
            /**
             * 在发现的后续效果内引用实际进入手牌的实体。
             */
            val DISCOVERED_CARD = EntitySelector.Chosen("discovered-card")
        }
    }
    /**
     * 从当前构筑对局的生成卡池随机获取一张牌并加入己方手牌。
     */
    data class GainRandomCard(
        /**
         * 文本限定的牌型，null 表示允许卡池中的任意牌型。
         */
        val cardType: CardTypeEnum?,
        /**
         * 限定的客户端职业编号，包含该职业的多职业牌也可入选。
         */
        val cardClass: Int? = null,
        /**
         * 限定的法术派系编号，与候选印刷的 SPELL_SCHOOL 标签匹配。
         */
        val spellSchool: Int? = null,
        /**
         * 候选随从需具有的种族，包含双种族及全部随从类型。
         */
        val race: CardRaceEnum? = null,
        /**
         * 限定候选卡牌的印刷法力值消耗。
         */
        val cost: Int? = null,
        /**
         * 为 true 时，候选随从必须具有传说稀有度。
         */
        val legendary: Boolean = false,
        /**
         * 随机选中的牌成功进入手牌后执行的效果，可通过 [GAINED_CARD] 引用该实体。
         */
        val afterGain: EffectProgram = EffectProgram.EMPTY,
    ) : Effect {
        companion object {
            /**
             * 在随机获取手牌的后续效果内引用实际入手的实体。
             */
            val GAINED_CARD = EntitySelector.Chosen("gained-card")
        }
    }

    /**
     * 在招募阶段发现一个指定等级的随从，选中的随从进入手牌并占用一个卡池副本。
     * 没有本局卡池时，结算器请求客户端给出的候选卡号。
     */
    data class DiscoverTavernMinion(
        /**
         * 结算时读取的确切酒馆等级，为 null 时使用当前招募玩家的酒馆等级。
         */
        val tier: IntValue?,
        /**
         * 没有可发现随从时加入手牌的替代卡号；为空时没有奖励。
         */
        val emptyReward: CardId? = null,
        /**
         * 允许从该等级及以下选取随从，入手时保留该随从自身的等级。
         */
        val upToTier: Boolean = false,
        /**
         * 候选随从必须具备的印刷关键字标签。
         */
        val requiredKeyword: String? = null,
        /**
         * 候选随从的印刷种族。双种族和全部种族随从均可匹配。
         */
        val race: CardRaceEnum? = null,
    ) : Effect
    /**
     * 从本局酒馆卡池随机获得一张随从或酒馆法术。随从入手后占用副本，法术立即归池。
     */
    data class GainRandomTavernCard(
        /**
         * 奖励的印刷类型，使用 MINION 或 BATTLEGROUND_SPELL。
         */
        val cardType: CardTypeEnum,
        /**
         * 指定本次奖励的确切等级，可读取法术当前的属性。未限定等级时可获得当前酒馆等级及以下的牌。
         */
        val tier: IntValue? = null,
        /**
         * 限制随从的印刷种族。为空时接受任意种族。
         */
        val race: CardRaceEnum? = null,
        /**
         * 候选随从必须具有的印刷关键字标签，例如 BATTLECRY 或 DEATHRATTLE。
         */
        val requiredKeyword: String? = null,
        /**
         * 为 true 时只获取控制者当前酒馆等级的牌，和固定等级互斥。
         */
        val currentTierOnly: Boolean = false,
        /**
         * 为 true 时仅获得可使随从获得属性值的酒馆法术。
         */
        val grantsMinionStats: Boolean = false,
        /**
         * 限定卡牌的印刷费用。未指定时接受任意费用。
         */
        val printedCost: Int? = null,
    ) : Effect {
        init {
            require(cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.BATTLEGROUND_SPELL))
            require(tier == null || !currentTierOnly && (tier !is IntValue.Constant || tier.value > 0))
            require(cardType == CardTypeEnum.MINION || race == null && requiredKeyword == null)
            require(!grantsMinionStats || cardType == CardTypeEnum.BATTLEGROUND_SPELL)
            require(printedCost == null || printedCost >= 0)
        }
    }
    /**
     * 在招募阶段发现一张酒馆法术，取得时立即归还卡池副本。
     */
    data class DiscoverTavernSpell(
        /**
         * 为 true 时包含当前等级以下的法术，否则只发现当前等级的法术。
         */
        val upToTier: Boolean,
    ) : Effect
    /**
     * 招募阶段让友方随从吞食一个酒馆随从，按其当前攻血给予永久增益。
     */
    data class ConsumeTavernMinion(
        /**
         * 吞食商品的友方随从。
         */
        val consumer: EntitySelector,
        /**
         * 使用被吞食随从当前攻血的倍数。
         */
        val multiplier: Int = 1,
        /**
         * 仅从当前生命值最高的酒馆随从中选择，平局时随机。
         */
        val highestHealth: Boolean = false,
    ) : Effect {
        init {
            require(multiplier > 0)
        }
    }

    /**
     * 从酒馆中的随从和法术中随机取一张置入手牌。手牌已满时商品留在酒馆。
     */
    data class StealTavernCard(
        /**
         * 为 true 时只从等级最高的商品中选择，并列时随机选取。
         */
        val highestTier: Boolean = false,
    ) : Effect
    /**
     * 随机将酒馆中的一个随从移入己方手牌，不支付购买费用。
     */
    data class StealRandomTavernMinion(
        /**
         * 随从需要具有的当前种族；为空时允许任意随从。
         */
        val race: CardRaceEnum? = null,
    ) : Effect
    /**
     * 从指定一方的牌库抽牌。
     */
    data class Draw(
        /**
         * 抽牌数量。
         */
        val count: Int = 1,
        /**
         * 抽牌的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
        /**
         * 每张牌实际进入手牌并结算抽牌事件后执行的效果。用 [DRAWN_CARD] 选中该牌。
         */
        val afterDraw: EffectProgram = EffectProgram.EMPTY,
    ) : Effect {
        companion object {
            /**
             * 在抽牌的后续效果内选中本次实际进入手牌的实体。
             */
            val DRAWN_CARD = EntitySelector.Chosen("drawn-card")
        }
    }

    /**
     * 从指定牌库抽取一张满足条件的牌，无匹配时跳过。
     */
    data class DrawFiltered(
        /**
         * 牌库中的牌需要满足的条件。
         */
        val condition: RuleCondition,
        /**
         * 抽牌的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
        /**
         * 牌进入手牌后执行的效果，可通过 [DRAWN_CARD] 引用本次抽取的实体。
         */
        val afterDraw: EffectProgram = EffectProgram.EMPTY,
        /**
         * 从不同卡牌中发现一张并抽取，而非随机抽取一张实体。
         */
        val discover: Boolean = false,
        /**
         * 从符合条件的牌中选取指定费用档位。并列的实体等概率入选。
         */
        val costRank: DrawCostRankEnum? = null,
        /**
         * 抽出卡牌的牌库所属阵营，默认使用抽牌方自己的牌库。
         */
        val deckSide: SideEnum = side,
    ) : Effect {
        companion object {
            /**
             * 在本次筛选抽牌的后续效果内选中实际进入手牌的牌。
             */
            val DRAWN_CARD = Draw.DRAWN_CARD
        }
    }
    /**
     * 从控制者牌库中发现一张满足条件的牌，将其当前复制置入手牌。
     * 原牌留在牌库，复制保留牌库附魔。没有候选或手牌已满时不生成牌。
     */
    data class DiscoverDeckCopy(
        /**
         * 候选牌需要满足的条件。
         */
        val condition: RuleCondition,
    ) : Effect
    /**
     * 消灭场上的一个随从。死亡效果结算后，为该随从的控制者随机召唤具有相同印刷费用的随从。
     */
    data class DestroyAndReplaceMinion(
        /**
         * 本次消灭的战场随从。
         */
        val target: EntitySelector,
        /**
         * 替代随从的数量，按战场空位依次召唤。
         */
        val count: Int,
    ) : Effect {
        init {
            require(count > 0)
        }
    }

    /**
     * 消灭选中的战场实体，或将已挂置的奥秘移入墓地。摧毁奥秘不会触发死亡事件。
     */
    data class Destroy(
        /**
         * 需要消灭的实体。
         */
        val targets: EntitySelector,
        /**
         * 是否按同批死亡处理。
         */
        val simultaneous: Boolean = false,
    ) : Effect
    /**
     * 消耗已装备武器的耐久度。耐久耗尽时结算武器离场及其亡语。
     */
    data class LoseWeaponDurability(
        /**
         * 选择一件已装备的武器。没有已装备的目标时跳过。
         */
        val weapon: EntitySelector,
        /**
         * 消耗的耐久点数。
         */
        val amount: Int,
    ) : Effect {
        init {
            require(amount > 0) { "耐久消耗需要正数" }
        }
    }
    /**
     * 摧毁所选已装备武器，并以离场前的属性结算后续效果。未选中武器时跳过该效果。
     */
    data class DestroyWeapon(
        /**
         * 最多选择一件已装备武器。
         */
        val weapon: EntitySelector,
        /**
         * 该武器被摧毁后结算的效果。
         */
        val reward: WeaponDestructionRewardEnum,
    ) : Effect
    /**
     * 从己方牌库或手牌随机召唤符合条件的随从，保留其实体和附魔。战场已满或没有候选时停止。
     */
    data class RecruitMinion(
        /**
         * 对每个随从判定的条件，Self 指向正在筛选的实体。
         */
        val condition: RuleCondition = RuleCondition.Always,
        /**
         * 首个随从的零基插入位置，省略时召唤到最右侧。
         */
        val position: IntValue? = null,
        /**
         * 最多召唤的数量，每次召唤后重新筛选剩余候选。
         */
        val count: Int = 1,
        /**
         * 为真时从手牌召唤，省略时从牌库召唤。
         */
        val fromHand: Boolean = false,
    ) : Effect
    /**
     * 为指定一方召唤卡牌实体。
     */
    data class Summon(
        /**
         * 被召唤卡牌的编号。
         */
        val cardId: CardId,
        /**
         * 接收召唤实体的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
        /**
         * 零基插入位置的表达式；null 表示未指定。
         */
        val position: IntValue? = null,
        /**
         * 召唤数量。
         */
        val count: Int = 1
    ) : Effect {
        constructor(cardId: CardId, side: SideEnum = SideEnum.FRIENDLY, position: Int, count: Int = 1) :
                this(cardId, side, IntValue.Constant(position), count)
    }

    /**
     * 尝试在己方战场召唤一个随从，战场已满时结算指定效果。
     */
    data class SummonWithOverflow(
        /**
         * 被召唤的随从卡号。
         */
        val cardId: CardId,
        /**
         * 零基插入位置，省略时放在战场右侧。
         */
        val position: IntValue?,
        /**
         * 本次召唤因战场已满而失败时执行的程序。
         */
        val whenFull: EffectProgram
    ) : Effect
    /**
     * 从己方牌库选取并免费施放一张法术，目标由游戏选择。牌库中的原实体离开牌库。
     */
    data class CastDeckSpell(
        /**
         * 限定可挂置的奥秘，排除已挂置的同名奥秘。
         */
        val secretOnly: Boolean = false,
        /**
         * 玩家从发现选项中选择法术，省略时按牌库中的卡牌实体等概率选取。
         */
        val discover: Boolean = false,
    ) : Effect

    /**
     * 由效果创建并施放一张指定的酒馆法术，可将其主目标绑定到选中的随从。
     */
    data class CastTavernSpell(
        /**
         * 需要施放的酒馆法术编号。
         */
        val cardId: CardId,
        /**
         * 接受法术的随从。目标已经离场时跳过施放，无目标法术省略。
         */
        val target: EntitySelector? = null,
    ) : Effect

    /**
     * 使本回合下一次买入的随从先获得属性，再乘以指定倍数。
     * @property attack 获得的攻击力。
     * @property health 获得的生命值。
     * @property multiplier 属性乘数。
     */
    data class BuffNextPurchasedMinion(val attack: IntValue, val health: IntValue, val multiplier: Int) : Effect {
        init { require(multiplier > 0) }
    }

    /**
     * 使相邻随从获得圣盾，已有圣盾时增加该圣盾可以额外抵挡的伤害次数。
     */
    data class ReinforceAdjacentShields(
        /**
         * 每个相邻随从当前已有的圣盾可以额外承受的伤害次数。
         */
        val extraHits: IntValue,
    ) : Effect

    /**
     * 从实际卡面读取来源随从成长后的攻血增益，更新其前两项脚本参数。
     */
    data object ImproveDisplayedTavernStats : Effect

    /**
     * 获取一张继承本次出售随从的攻血与额外关键词的磁力卫星。卡库中存在同名实体时使用实际发放的卡号。
     */
    data object GainSoldMinionSatellite : Effect

    /**
     * 在己方招募阶段单独结算目标随从当前启用的回合结束能力。
     */
    data class TriggerFriendlyEndOfTurn(
        /**
         * 选择另一个友方随从。
         */
        val target: EntitySelector,
    ) : Effect

    /**
     * 在本场战斗首次有空位时，从手牌召唤攻击力最高的鱼人。
     */
    data class SummonHighestAttackHandMurlocs(
        /**
         * 本次可召唤的鱼人数量。
         */
        val count: Int,
    ) : Effect

    /**
     * 每场战斗中首次有空位时召唤指定的星元自动机，并赋予来源随从拥有的额外关键词。
     */
    data class SummonPrototype(
        /**
         * 普通或金色星元自动机的卡号。
         */
        val automaton: CardId,
    ) : Effect

    /**
     * 出售一个友方随从，使能力来源获得其额外关键词和指定倍数的当前属性值。
     */
    data class SellForStatsAndKeywords(
        /**
         * 待出售的友方随从。
         */
        val target: EntitySelector,
        /**
         * 属性值的倍数，额外关键词各获得一次。
         */
        val multiplier: Int,
    ) : Effect {
        init {
            require(multiplier > 0)
        }
    }

    /**
     * 连续施放从当前赛制法术池独立抽取的法术，由游戏选择目标和选项。
     */
    data class CastRandomSpell(
        /**
         * 结算时要求的精确印刷费用。提供时需同时满足 [filter]。法术自身的费用无需支付。
         */
        val cost: IntValue? = null,
        /**
         * 每次抽取法术时使用的费用范围、职业和奥秘限制。
         */
        val filter: RandomSpellFilter = RandomSpellFilter(),
        /**
         * 施放次数。每个法术结算后再抽取下一个。
         */
        val count: Int = 1,
    ) : Effect {
        init {
            require(count > 0)
        }
    }

    /**
     * 消耗能力控制者的全部可用法力值，再结算程序。即使支付零点也会结算。
     */
    data class SpendAllMana(
        /**
         * 支付后结算的效果程序。可用 [IntValue.SpentMana] 读取本次实际消耗量。
         */
        val program: EffectProgram,
    ) : Effect

    /**
     * 消耗能力控制者当前的全部可用法力值，按实际消耗量召唤随从。
     */
    data class SpendManaForSummon(
        /**
         * 从零开始的战场插入位置。省略时召唤在最右侧。
         */
        val position: IntValue? = null,
        /**
         * 每消耗一点法力值召唤一次的随从卡号。省略时随机召唤一个印刷费用等于实际消耗量的随从。
         */
        val minionId: CardId? = null,
    ) : Effect

    /**
     * 从本局构筑随机召唤池中选取符合印刷属性的随从，将其召唤到指定阵营的战场。
     */
    data class SummonRandomMinion(
        /**
         * 候选随从的印刷法力值消耗，省略时不限费用。
         */
        val cost: Int? = null,
        /**
         * 从零开始的战场插入位置。省略时将随从召唤在最右侧。
         */
        val position: IntValue? = null,
        /**
         * 候选随从需具有的印刷种族。双种族和全部随从类型也参与匹配。
         */
        val race: CardRaceEnum? = null,
        /**
         * 为真时仅从印刷稀有度为传说的随从中选取。
         */
        val legendary: Boolean = false,
        /**
         * 最多召唤的数量，每个随从单独抽取。指定插入位置时，后续随从依序排在已召唤随从的右侧。
         */
        val count: Int = 1,
        /**
         * 候选随从的印刷费用区间，包含两端。区间上限使用 Int.MAX_VALUE 时表示没有上限。
         */
        val costRange: IntRange? = null,
        /**
         * 候选随从必须具有的印刷关键词标签，例如 TAUNT 或 DEATHRATTLE。
         */
        val keyword: String? = null,
        /**
         * 从当前能力上下文取得候选随从的印刷费用。与固定费用或费用区间互斥。
         * 模拟器向随机随从池提供求值后的 [cost]。
         */
        val costValue: IntValue? = null,
        /**
         * 以指定随从的印刷费用筛选候选。若指定的是死亡事件中的死者，使用其死亡时的卡牌身份。
         * 与其他费用条件互斥。随机随从池通过 [cost] 读取结果。
         */
        val printedCostOf: EntitySelector? = null,
        /**
         * 接收随从的玩家阵营，以能力控制者为参照。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        init {
            require(side != SideEnum.ANY) { "随机召唤需要单一阵营" }
            require(printedCostOf == null || cost == null && costRange == null && costValue == null) { "印刷费用来源与其他费用条件互斥" }
            require(costValue == null || cost == null && costRange == null) { "动态费用不能同时指定固定费用或区间" }
            require(cost == null || cost >= 0) { "召唤费用不能为负数" }
            require(costRange == null || costRange.first >= 0 && !costRange.isEmpty()) { "召唤费用范围无效" }
            require(count > 0) { "随机召唤需要正数数量" }
        }
    }

    /**
     * 为目标附加指定附魔。
     */
    data class Enchant(
        /**
         * 接受附魔的实体。
         */
        val targets: EntitySelector,
        /**
         * 需要附加的附魔定义。
         */
        val enchantment: EnchantmentDefinition,
    ) : Effect

    /**
     * 调整控制者接下来从手牌使用的指定卡牌的费用。每使用一张符合条件的牌消耗一次。
     */
    data class NextCardCost(
        /**
         * 对每张己方手牌求值的条件，Self 指该手牌。
         */
        val filter: RuleCondition,
        /**
         * 正值增加费用，负值减少费用。
         */
        val adjustment: Int,
        /**
         * 可使用的符合条件的卡牌张数。
         */
        val uses: Int = 1,
        /**
         * 是否在本回合结束时移除未使用的次数。
         */
        val untilTurnEnd: Boolean = false,
    ) : Effect {
        init {
            require(uses > 0 && adjustment != 0)
        }
    }

    /**
     * 在效果开始时读取属性修正量，并为每个选中实体附加相应的属性附魔。
     */
    data class ModifyStats(
        /**
         * 接受属性修正的实体。
         */
        val targets: EntitySelector,
        /**
         * 攻击力修正量，省略时保留攻击力。
         */
        val attack: IntValue? = null,
        /**
         * 生命值上限修正量，省略时保留生命值。
         */
        val health: IntValue? = null,
        /**
         * 本次修正的持续时间。
         */
        val duration: EffectDurationEnum = EffectDurationEnum.PERMANENT,
        /**
         * 武器的耐久上限修正量。目标必须是武器。优先修改 HEALTH，仅观测到 DURABILITY 时修改该标签。
         */
        val durability: IntValue? = null,
    ) : Effect {
        init {
            require(attack != null || health != null || durability != null) { "属性修正需要攻击力、生命值或耐久度" }
            require(health == null || durability == null) { "同一属性修正不能同时指定生命值和耐久度" }
        }
    }

    /**
     * 为指定一方生成并装备卡号对应的武器，替换时结算旧武器的亡语。
     * 装备效果不消耗手牌或法力，也不触发新武器的战吼。
     */
    data class EquipWeapon(
        /**
         * 武器卡牌编号。
         */
        val cardId: CardId,
        /**
         * 装备武器的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
    ) : Effect {
        init {
            require(side != SideEnum.ANY) { "装备武器需要指定所属方" }
        }
    }

    /**
     * 将选中战场随从的攻击力翻倍。持续光环在翻倍后生效，先前的临时增益到期时其翻倍部分一并失效。
     */
    data class DoubleAttack(
        /**
         * 需要翻倍攻击力的随从。
         */
        val targets: EntitySelector,
    ) : Effect

    /**
     * 将场上随从的攻击力设为指定值。持续光环仍在赋值后的攻击力上生效。
     */
    data class SetAttack(
        /**
         * 需要设置攻击力的随从。
         */
        val targets: EntitySelector,
        /**
         * 设置的非负攻击力。
         */
        val value: Int,
    ) : Effect {
        init {
            require(value >= 0) { "攻击力不能为负数" }
        }
    }

    /**
     * 将场上随从的生命上限设为指定值并清除已有伤害。该效果不会产生治疗事件。
     */
    data class SetHealth(
        /**
         * 需要设置生命上限的随从。
         */
        val targets: EntitySelector,
        /**
         * 设置的非负生命上限。
         */
        val value: Int,
    ) : Effect {
        init {
            require(value >= 0) { "生命值不能为负数" }
        }
    }

    /**
     * 同时设置场上随从的攻击力与生命上限，清除已有伤害，并保留持续光环的修正。
     * @property targets 结算开始时选择一次的随从。
     * @property attack 非负的攻击力。
     * @property health 非负的生命上限。
     */
    data class SetStats(val targets: EntitySelector, val attack: Int, val health: Int) : Effect {
        init {
            require(attack >= 0 && health >= 0) { "攻击力和生命值不能为负数" }
        }
    }

    /**
     * 同时互换各目标的当前攻击力和剩余生命值。旧攻击力成为新生命上限，已有伤害清零。
     * 赋值可被沉默，持续光环在赋值后继续生效。
     * @property targets 结算开始时选择一次的场上随从。
     */
    data class SwapAttackHealth(val targets: EntitySelector) : Effect

    /**
     * 为目标授予能力。
     */
    data class GrantAbility(
        /**
         * 接受能力的实体。
         */
        val targets: EntitySelector,
        /**
         * 需要授予的能力定义。
         */
        val ability: AbilityDefinition,
        /**
         * 授予能力的持续时间。
         */
        val duration: EffectDurationEnum = EffectDurationEnum.PERMANENT
    ) : Effect

    /**
     * 将单个战场随从返回当前控制者手牌；手牌已满时在战场消灭该随从。
     */
    data class ReturnToHand(
        /**
         * 需要返回手牌的随从。
         */
        val targets: EntitySelector,
        /**
         * 随从成功回手并重置为印刷属性后获得的附魔。
         */
        val handEnchantment: EnchantmentDefinition? = null,
    ) : Effect
    /**
     * 沉默所选实体。
     */
    data class Silence(
        /**
         * 需要沉默的实体。
         */
        val targets: EntitySelector,
    ) : Effect

    /**
     * 在招募阶段触发一个己方在场随从的战吼。战吼以该随从为来源，目标和发现由游戏决定。
     */
    data class TriggerTavernBattlecry(
        /**
         * 需要触发战吼的单个己方随从。
         */
        val target: EntitySelector,
    ) : Effect

    /**
     * 触发场上目标随从当前生效的所有亡语。目标随从继续留场，除非亡语本身使其离场。
     */
    data class TriggerDeathrattles(
        /**
         * 需要触发亡语的随从。
         */
        val targets: EntitySelector,
    ) : Effect
    /**
     * 改变目标实体的控制者。
     */
    data class ChangeController(
        /**
         * 需要改变控制者的实体。
         */
        val targets: EntitySelector,
        /**
         * 获得控制权的阵营。
         */
        val side: SideEnum,
    ) : Effect
    /**
     * 将目标变形为指定卡牌。
     */
    data class Transform(
        /**
         * 需要变形的实体。
         */
        val targets: EntitySelector,
        /**
         * 变形后的卡牌编号。
         */
        val cardId: CardId,
    ) : Effect
    /**
     * 将战场随从随机变形，以各目标的印刷费用计算结果费用。
     */
    data class Evolve(
        /**
         * 本次变形的战场随从。
         */
        val targets: EntitySelector,
        /**
         * 正数表示异变，负数表示衰变。零表示仅在目标印刷费用的卡池中变形。
         */
        val costChange: Int,
    ) : Effect
    /**
     * 将能力来源的手牌升级为已腐蚀形态，保留其手牌附魔和位置。
     */
    data class Corrupt(
        /**
         * 腐蚀后的卡牌编号。
         */
        val cardId: CardId,
    ) : Effect
    /**
     * 将当前酒馆中的随从商品变形为与所选随从同类型的随从，每个商品保持原有酒馆等级。
     */
    data class TransformTavernMinions(
        /**
         * 在变形开始时提供随从类型的场上目标。
         */
        val typeSource: EntitySelector,
    ) : Effect

    /**
     * 将当前酒馆中的一个随机非金色随从永久变为金色，保留其附魔和商品位置。
     */
    data object MakeRandomTavernMinionGolden : Effect

    /**
     * 发现并替换己方当前的主英雄技能。
     */
    data object DiscoverTavernHeroPower : Effect

    /**
     * 按本次购买商品的等级推进英雄技能，达到印刷要求后领取三连奖励并开始下一轮。
     */
    data class AdvanceTavernPurchaseTiers(
        /**
         * 每一轮需要购买的总等级。
         */
        val requiredTiers: Int,
    ) : Effect

    /**
     * 将击杀本随从的敌方随从复制到手牌，保留能力、附魔与最大生命值。
     */
    data object CopyTavernKiller : Effect

    /**
     * 将酒馆里的商品依次置入手牌，直到货架为空或手牌已满。
     */
    data object StealTavernStock : Effect

    /**
     * 使本回合购买所有酒馆法术的铸币消耗减少指定数值。
     */
    data class DiscountTavernSpellsThisTurn(
        /**
         * 每件酒馆法术在招募阶段减少的铸币数，购买费用最低为零。
         */
        val amount: IntValue,
    ) : Effect

    /**
     * 将一个与选中随从同类型的随从作为商品加入当前酒馆。
     */
    data class AddMatchingTavernMinion(
        /**
         * 提供当前随从类型的场上目标。
         */
        val target: EntitySelector,
    ) : Effect

    /**
     * 将选中酒馆随从的当前复制置入招募玩家的手牌，继承其附魔和能力。
     */
    data class GainTavernCopy(
        /**
         * 酒馆中的随从商品。
         */
        val target: EntitySelector,
    ) : Effect

    /**
     * 复制目标卡牌或实体。
     */
    data class Copy(
        /**
         * 需要复制的目标。
         */
        val target: EntitySelector,
        /**
         * 接收复制实体的阵营。
         */
        val side: SideEnum = SideEnum.FRIENDLY,
        /**
         * 复制基础卡牌或当前实体。
         */
        val kind: CopyKindEnum = CopyKindEnum.CURRENT_ENTITY,
        /**
         * 零基插入位置的表达式；null 表示未指定。
         */
        val position: IntValue? = null
    ) : Effect

    /**
     * 根据条件选择需要结算的程序。
     */
    data class Conditional(
        /**
         * 决定执行分支的条件。
         */
        val condition: RuleCondition,
        /**
         * 条件满足时结算的程序。
         */
        val thenProgram: EffectProgram,
        /**
         * 条件不满足时结算的程序。
         */
        val elseProgram: EffectProgram = EffectProgram.EMPTY
    ) : Effect
    /**
     * 重复结算效果程序。
     */
    data class Repeat(
        /**
         * 重复次数的整数表达式。
         */
        val times: IntValue,
        /**
         * 需要重复结算的程序。
         */
        val program: EffectProgram,
    ) : Effect
    /**
     * 对目标反复造成伤害直至死亡。
     */
    data class DamageUntilDeath(
        /**
         * 接受伤害的实体。
         */
        val targets: EntitySelector,
        /**
         * 每次伤害量的整数表达式。
         */
        val amount: IntValue,
        /**
         * 伤害的来源类别。
         */
        val kind: DamageKindEnum = DamageKindEnum.ABILITY
    ) : Effect

    /**
     * 从带权重的效果程序中选择一个分支。
     */
    class RandomChoice(outcomes: List<WeightedProgram>) : Effect {
        /**
         * 可随机选中的带权重程序。
         */
        val outcomes = frozenList(outcomes)
    }

    /**
     * 生成需要调用方回答的模拟选择。
     */
    class Choose(
        /**
         * 用于恢复选择的请求名称。
         */
        val key: String,
        options: List<ChoiceOption>
    ) : Effect {
        /**
         * 可选的效果程序。
         */
        val options = frozenList(options)
    }

    /**
     * 选择一次目标，并仅在嵌套程序中以 Chosen(key) 读取；同名外层目标在该程序内被遮蔽。
     */
    data class BindTargets(
        /**
         * 目标绑定名称。
         */
        val key: String,
        /**
         * 需要绑定的实体。
         */
        val targets: EntitySelector,
        /**
         * 读取绑定目标的嵌套程序。
         */
        val program: EffectProgram,
    ) : Effect
    /**
     * 按顺序结算效果程序。
     */
    data class Sequence(
        /**
         * 需要结算的效果程序。
         */
        val program: EffectProgram,
    ) : Effect
    /**
     * 声明当前不支持的机制。
     */
    data class Unsupported(
        /**
         * 不支持的机制说明。
         */
        val feature: String,
    ) : Effect
    /**
     * 使来源依次攻击所选目标。
     */
    data class ForcedAttackSequence(
        /**
         * 发起攻击的实体。
         */
        val attacker: EntitySelector,
        /**
         * 依次攻击的目标。
         */
        val targets: EntitySelector,
        /**
         * 是否随机排列目标顺序。
         */
        val randomOrder: Boolean = true
    ) : Effect
    /**
     * 在结算时计算效果程序。
     */
    data class Compute(
        /**
         * 根据能力上下文计算程序的函数。
         */
        val computation: EffectComputation,
    ) : Effect
}

/**
 * 带相对权重的随机分支程序。
 */
data class WeightedProgram(
    /**
     * 分支的相对权重。
     */
    val weight: Double,
    /**
     * 分支选中后结算的程序。
     */
    val program: EffectProgram,
)
/**
 * 模拟选择中的候选程序。
 */
data class ChoiceOption(
    /**
     * 用于恢复选择的选项 ID。
     */
    val id: ChoiceOptionId,
    /**
     * 选项的展示文本。
     */
    val label: String,
    /**
     * 选中后结算的程序。
     */
    val program: EffectProgram,
)

/** 复杂卡牌只读取不可变上下文并返回程序；实现不得依赖外部可变状态。 */
fun interface EffectComputation {
    /**
     * 根据只读能力上下文生成效果程序。
     */
    fun evaluate(context: AbilityContext): EffectProgram
}

/**
 * 计算效果时使用的模拟能力上下文。
 */
class AbilityContext(
    /**
     * 当前分支的模拟状态。
     */
    val state: SimulationState,
    /**
     * 当前能力的来源实体。
     */
    val source: SimEntityRef,
    /**
     * 当前能力的控制者玩家 ID。
     */
    val controllerId: PlayerId,
    selections: Map<String, List<SimEntityRef>> = emptyMap(),
    /**
     * 触发当前能力的事件；没有时为 null。
     */
    val event: SimulationEvent? = null,
    /**
     * 事件关联实体的最后有效信息；没有时为 null。
     */
    val lastKnown: LastKnownEntity? = null,
    /**
     * 当前能力实例的标识；没有时为 null。
     */
    val abilityInstanceId: AbilityInstanceId? = null,
    /**
     * 当前战吼是否由招募效果触发并由游戏自动选择目标和发现结果。
     */
    val automaticBattlecry: Boolean = false,
    /**
     * 当前程序所属 [Effect.SpendAllMana] 的实付法力值。在支付程序之外为 null。
     */
    val spentMana: Int? = null,
) {
    /**
     * 按目标槽名称索引的已选模拟实体。
     */
    val selections = frozenMap(selections.mapValues { frozenList(it.value) })
}

/**
 * 附魔声明与运行实例分开；属性修正和获得能力一起参与复制与沉默。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class EnchantmentDefinition(
    /**
     * 附魔定义的标识。
     */
    val id: EnchantmentId,
    modifiers: Map<String, Int> = emptyMap(),
    abilities: List<AbilityDefinition> = emptyList(),
    /**
     * 附魔的持续时间。
     */
    val duration: EffectDurationEnum = EffectDurationEnum.PERMANENT,
    /**
     * 附魔是否可被沉默移除。
     */
    val removableBySilence: Boolean = true,
) {
    /**
     * 按协议标签索引的整数修正量。
     */
    val modifiers = frozenMap(modifiers)
    /**
     * 此附魔授予的能力定义。
     */
    val abilities = frozenList(abilities)
}

/**
 * 光环的目标与附魔定义。
 */
data class AuraDefinition(
    /**
     * 接受光环的实体。
     */
    val targets: EntitySelector,
    /**
     * 光环提供的附魔定义。
     */
    val enchantment: EnchantmentDefinition,
    /**
     * 为 true 时，获得酒馆随从或其当前复制会保留此光环提供的攻血。
     */
    val retainTavernStats: Boolean = false,
    /**
     * 按光环来源的当前状态求值，乘以附魔的各项整数修正量。为空时使用原修正量。
     */
    val multiplier: IntValue?,
) {
    /**
     * 以固定的属性修正量创建光环。
     */
    constructor(targets: EntitySelector, enchantment: EnchantmentDefinition, retainTavernStats: Boolean = false) :
        this(targets, enchantment, retainTavernStats, null)

    /**
     * 复制光环的目标和附魔，保留当前倍率表达式。
     */
    fun copy(targets: EntitySelector = this.targets, enchantment: EnchantmentDefinition = this.enchantment,
             retainTavernStats: Boolean = this.retainTavernStats): AuraDefinition =
        AuraDefinition(targets, enchantment, retainTavernStats, multiplier)

    init {
        if (retainTavernStats) require(enchantment.abilities.isEmpty() &&
                enchantment.modifiers.keys.all { it == "ATK" || it == "HEALTH" })
    }
}
