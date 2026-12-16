package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.ZoneEnum

/**
 * 选择、附魔与常用目标的声明辅助接口。
 * @author 肖嘉威
 * @date 2026/10/25
 */
@CardRulesDsl
class RandomChoiceBuilder {
    private val outcomes = mutableListOf<WeightedProgram>()

    /**
     * 追加一个随机分支；weight 为相对权重，不要求所有权重之和为一。
     */
    fun outcome(weight: Double = 1.0, block: EffectProgramBuilder.() -> Unit) {
        outcomes += WeightedProgram(weight, effectProgram(block))
    }

    /**
     * 将当前声明生成不可变结果。
     */
    fun build(): List<WeightedProgram> = frozenList(outcomes)
}

/**
 * 构建模拟选择的候选程序。
 */
@CardRulesDsl
class ChoiceBuilder {
    private val options = mutableListOf<ChoiceOption>()

    /**
     * 追加一个可选程序；id 用于恢复选择，label 为展示文本。
     */
    fun option(id: ChoiceOptionId, label: String = id, block: EffectProgramBuilder.() -> Unit) {
        options += ChoiceOption(id, label, effectProgram(block))
    }

    /**
     * 将当前声明生成不可变结果。
     */
    fun build(): List<ChoiceOption> = frozenList(options)
}

/**
 * 声明附魔的属性修正、附加能力和持续时间。
 */
fun enchantment(id: EnchantmentId, block: EnchantmentBuilder.() -> Unit): EnchantmentDefinition =
    EnchantmentBuilder(id).apply(block).build()

/**
 * 构建包含修正和能力的附魔定义。
 */
@CardRulesDsl
class EnchantmentBuilder(private val id: EnchantmentId) {
    private val modifiers = linkedMapOf<String, Int>()
    private val abilities = mutableListOf<AbilityDefinition>()
    /**
     * 附魔的持续时间，默认为永久。
     */
    var duration: EffectDurationEnum = EffectDurationEnum.PERMANENT
    /**
     * 附魔是否可被沉默移除。
     */
    var removableBySilence: Boolean = true

    /**
     * 设置攻击力修正量；正数增加，负数减少，重复调用覆盖之前的修正量。
     */
    fun attack(amount: Int) {
        modifiers["ATK"] = amount
    }

    /**
     * 设置生命上限修正量；不是将生命值直接设为 amount。
     */
    fun health(amount: Int) {
        modifiers["HEALTH"] = amount
    }

    /**
     * 设置费用修正量；负数表示减费，重复调用覆盖之前的修正量。
     */
    fun cost(amount: Int) {
        modifiers["COST"] = amount
    }

    /**
     * 设置指定协议标签的整数修正量，不是设置标签的最终值。
     */
    fun modifier(tag: String, amount: Int) {
        modifiers[tag] = amount
    }

    /**
     * 追加通过此附魔授予的能力。
     */
    fun ability(definition: AbilityDefinition) {
        abilities += definition
    }

    /**
     * 声明此附魔授予的亡语能力。
     */
    fun deathrattle(id: AbilityId, block: AbilityBuilder.() -> Unit) {
        abilities += AbilityBuilder(id, AbilityKindEnum.DEATHRATTLE).apply(block).build()
    }

    /**
     * 声明此附魔授予的事件触发能力；window 和 sourcePolicy 决定结算时机及来源要求。
     */
    fun triggered(
        id: AbilityId, event: EventKindEnum, condition: RuleCondition = RuleCondition.Always,
        window: TriggerWindowEnum = TriggerWindowEnum.AFTER_EVENT,
        sourcePolicy: TriggerSourcePolicyEnum = TriggerSourcePolicyEnum.SNAPSHOT,
        block: AbilityBuilder.() -> Unit
    ) {
        abilities += AbilityBuilder(id, AbilityKindEnum.TRIGGER).apply {
            trigger = TriggerSpec(event, condition, window, sourcePolicy)
        }.apply(block).build()
    }

    /**
     * 将当前声明生成不可变结果。
     */
    fun build() = EnchantmentDefinition(id, modifiers, abilities, duration, removableBySilence)
}

/**
 * 选择当前能力的来源实体。
 */
fun self(): EntitySelector = EntitySelector.Self

/**
 * 引用已声明的目标槽；key 必须与 target 或 bindTargets 使用的名称一致。
 */
fun chosen(key: String = "target"): EntitySelector = EntitySelector.Chosen(key)

/**
 * 选择当前能力控制者的英雄。
 */
fun friendlyHero(): EntitySelector = EntitySelector.Hero(SideEnum.FRIENDLY)

/**
 * 选择当前能力控制者对方的英雄。
 */
fun enemyHero(): EntitySelector = EntitySelector.Hero(SideEnum.ENEMY)

/**
 * 选择当前能力控制者一方的随从。
 */
fun friendlyMinions(): EntitySelector = EntitySelector.Minions(SideEnum.FRIENDLY)

/**
 * 选择当前能力控制者对方的随从。
 */
fun enemyMinions(): EntitySelector = EntitySelector.Minions(SideEnum.ENEMY)

/**
 * 选择双方随从。
 */
fun allMinions(): EntitySelector = EntitySelector.Minions(SideEnum.ANY)

/**
 * 选择指定阵营的英雄和随从；默认包括双方。
 */
fun characters(side: SideEnum = SideEnum.ANY): EntitySelector = EntitySelector.Characters(side)

/**
 * 选择当前触发事件的目标实体。
 */
fun eventTarget(): EntitySelector = EntitySelector.EventTarget

/**
 * 选择指定阵营、指定区域中的实体；side 默认为当前能力控制者一方。
 */
fun inZone(zone: ZoneEnum, side: SideEnum = SideEnum.FRIENDLY): EntitySelector = EntitySelector.InZone(zone.name, side)

/**
 * 构建严格小于条件；在模拟结算时比较，不在声明规则时计算。
 */
infix fun IntValue.lessThan(other: IntValue): RuleCondition = RuleCondition.LessThan(this, other)

/**
 * 构建严格小于条件；在模拟结算时比较，不在声明规则时计算。
 */
infix fun IntValue.lessThan(other: Int): RuleCondition = this lessThan IntValue.Constant(other)

/**
 * 构建严格大于条件；在模拟结算时比较，不在声明规则时计算。
 */
infix fun IntValue.greaterThan(other: IntValue): RuleCondition = RuleCondition.GreaterThan(this, other)

/**
 * 构建严格大于条件；在模拟结算时比较，不在声明规则时计算。
 */
infix fun IntValue.greaterThan(other: Int): RuleCondition = this greaterThan IntValue.Constant(other)

/**
 * 构建所有子条件均满足时成立的条件。
 */
infix fun RuleCondition.and(other: RuleCondition): RuleCondition = RuleCondition.All(listOf(this, other))

/**
 * 构建原条件的逻辑取反。
 */
operator fun RuleCondition.not(): RuleCondition = RuleCondition.Not(this)

/**
 * 构建任一子条件满足时成立的条件。
 */
infix fun RuleCondition.or(other: RuleCondition): RuleCondition = !(!this and !other)

/**
 * 随机选择候选。
 * @param count 选择数量。
 * @param distinct 为 true 时不重复选择同一实体。
 */
fun randomTarget(candidates: EntitySelector, count: Int = 1, distinct: Boolean = true): EntitySelector =
    EntitySelector.Random(candidates, count, distinct)

/**
 * 从当前选择器的结果中排除 excluded 选择到的实体。
 */
fun EntitySelector.except(excluded: EntitySelector): EntitySelector = EntitySelector.Except(this, excluded)

/**
 * 仅保留满足 condition 的候选实体。
 */
fun EntitySelector.where(condition: RuleCondition): EntitySelector = EntitySelector.Filtered(this, condition)

/**
 * 读取目标的数值协议标签，得到在结算时求值的表达式。
 */
fun tag(target: EntitySelector, name: String): IntValue = IntValue.Tag(target, name)

/**
 * 引用当前能力已声明的整数记忆，不在声明阶段读取运行值。
 */
fun memory(key: String): IntValue = IntValue.Memory(key)

/**
 * 构建相加表达式，在效果结算时求值。
 */
operator fun IntValue.plus(other: IntValue): IntValue = IntValue.Add(this, other)

/**
 * 构建相加表达式，在效果结算时求值。
 */
operator fun IntValue.plus(other: Int): IntValue = IntValue.Add(this, IntValue.Constant(other))

/**
 * 构建与整数相乘的表达式，在效果结算时求值。
 */
operator fun IntValue.times(other: Int): IntValue = IntValue.Multiply(this, IntValue.Constant(other))
