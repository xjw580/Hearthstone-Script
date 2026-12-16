package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.ZoneEnum

/**
 * Kotlin 卡牌规则声明入口；构建完成后不共享构建器中的可变集合。
 * @author 肖嘉威
 * @date 2026/10/25
 */
@DslMarker
annotation class CardRulesDsl

/**
 * 声明并构建不可变规则包。
 * @param version 规则包版本标识，与 SDK 版本独立。
 */
fun ruleSet(version: String, block: RuleSetBuilder.() -> Unit): RuleSet =
    RuleSetBuilder(version).apply(block).build()

/**
 * 收集插件声明的卡牌规则并生成规则包。
 */
@CardRulesDsl
class RuleSetBuilder(version: String) {
    private val builder = RuleSet.Builder(version)

    /**
     * 合入另一个规则包；同一卡号冲突时必须通过 overrideCard 明确覆盖。
     */
    fun include(rules: RuleSet) = builder.include(rules)

    /**
     * 声明一张卡的规则；cardId 为卡牌编号，重复声明会报错。
     */
    fun card(cardId: CardId, block: CardDefinitionBuilder.() -> Unit) =
        builder.card(CardDefinitionBuilder(cardId).apply(block).build())

    /**
     * 明确覆盖同一卡号的规则；覆盖标记在规则包被 include 时仍然保留。
     */
    fun overrideCard(cardId: CardId, block: CardDefinitionBuilder.() -> Unit) =
        builder.overrideCard(CardDefinitionBuilder(cardId).apply(block).build())

    /**
     * 根据当前声明生成不可变结果，后续修改构建器不会改变已生成的集合。
     */
    fun build(): RuleSet = builder.build()
}

/**
 * 声明单张卡牌的基础属性与能力。
 */
@CardRulesDsl
class CardDefinitionBuilder(private val cardId: CardId) {
    /**
     * 设为 true 时，此牌只能在己方战场尚有空位时从手牌打出。
     */
    var requiresBoardSpace: Boolean = false
    private val tags = linkedMapOf<String, String>()
    private var twinspellCopy: CardId? = null
    private var tavernGoldenCardId: CardId? = null
    private var tavernTrinketDbfId: Int? = null
    private var tavernSpellDbfId: Int? = null
    private var races: Set<CardRaceEnum>? = null
    private val abilities = mutableListOf<AbilityDefinition>()
    private val unsupported = linkedSetOf<String>()

    /**
     * 声明酒馆英雄取得此饰品时使用的 DBF 编号。
     */
    fun tavernTrinket(dbfId: Int) {
        require(dbfId > 0)
        tavernTrinketDbfId = dbfId
    }

    /**
     * 声明能在施法记录中按 DBF 编号识别的酒馆法术。
     */
    fun tavernSpell(dbfId: Int) {
        require(dbfId > 0)
        tavernSpellDbfId = dbfId
    }

    /** 生成实体所需基础资料，不覆盖从游戏日志导入的实例数值。 */
    fun base(type: String, cost: Int? = null, attack: Int? = null, health: Int? = null) {
        tags["CARDTYPE"] = type
        cost?.let { tags["COST"] = it.toString() }
        attack?.let { tags["ATK"] = it.toString() }
        health?.let { tags["HEALTH"] = it.toString() }
    }

    /**
     * 将此法术声明为双生法术。副本必须是已注册的独立法术，其效果和费用由对应卡号提供。
     */
    fun twinspell(copyCardId: CardId) {
        require(copyCardId.isNotBlank() && copyCardId != cardId)
        twinspellCopy = copyCardId
        tags["TWINSPELL"] = "1"
    }

    /**
     * 指定当前普通随从三连时生成的金色卡号。
     */
    fun tavernGoldenCard(cardId: CardId) {
        require(cardId.isNotBlank() && cardId != this.cardId)
        tavernGoldenCardId = cardId
    }
    /**
     * 使用卡牌或英雄技能时产生的待生效过载，召唤不会触发。
     */
    fun overload(amount: Int) {
        require(amount >= 0) { "过载数量不能为负数" }
        tags["OVERLOAD"] = amount.toString()
    }

    /**
     * 声明生成卡牌实体时使用的基础属性；省略的数值保持未声明，不覆盖实时日志中的属性。
     */
    fun base(type: CardTypeEnum, cost: Int? = null, attack: Int? = null, health: Int? = null) =
        base(type.name, cost, attack, health)

    /**
     * 设置基础协议标签；name 和 value 使用日志协议名称及原始值，相同标签后写入的值生效。
     */
    fun baseTag(name: String, value: String) {
        tags[name] = value
    }

    /**
     * 声明完整的印刷种族；不传参数表示确定没有种族。
     */
    fun baseRaces(vararg races: CardRaceEnum) {
        this.races = races.toSet()
    }

    /**
     * 追加一个已构建的能力定义。
     */
    fun ability(definition: AbilityDefinition) {
        abilities += definition
    }

    /**
     * 声明打出此卡时结算的能力；id 用于区分这张卡的能力。
     */
    fun onPlay(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.PLAY, block)

    /**
     * 声明需要主动使用的能力，例如英雄技能或地标效果。
     */
    fun activated(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.ACTIVATED, block)

    /**
     * 声明战吼能力；目标通过 target 声明，效果通过 effect 声明。
     */
    fun battlecry(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.BATTLECRY, block)

    /**
     * 声明连击能力。控制者在本回合已打出过其他牌时，打出此牌才会选择连击目标并执行效果。
     */
    fun combo(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.COMBO, block)

    /**
     * 声明连击未激活时的出牌效果。配合 [combo] 为同一张牌声明两种互斥效果。
     */
    fun withoutCombo(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.WITHOUT_COMBO, block)

    /**
     * 声明流放能力。仅从手牌两端打出此牌时才选择本能力的目标并执行效果。
     */
    fun outcast(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.OUTCAST, block)

    /**
     * 声明压轴能力。出牌用尽法力值时才选择此能力的目标并执行效果。
     */
    fun finale(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.FINALE, block)

    /**
     * 声明亡语能力，效果在死亡结算时执行。
     */
    fun deathrattle(id: AbilityId, block: AbilityBuilder.() -> Unit) = add(id, AbilityKindEnum.DEATHRATTLE, block)

    /**
     * 声明响应指定事件的能力。
     * @param condition 触发条件。
     * @param window 事件前后时机，具体支持范围由模拟器决定。
     * @param sourcePolicy 能力进入队列后，来源离场是否仍可执行。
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
     * 声明持续作用于 targets 的光环；condition 控制光环是否生效，enchantment 描述属性或能力变化。
     * 设置 [retainTavernStats] 会在获得酒馆随从或其当前复制时保留攻血修正。
     */
    fun aura(
        id: AbilityId,
        targets: EntitySelector,
        enchantment: EnchantmentDefinition,
        condition: RuleCondition = RuleCondition.Always,
        retainTavernStats: Boolean = false,
    ) {
        abilities += AbilityDefinition(
            id,
            AbilityKindEnum.AURA,
            condition = condition,
            aura = AuraDefinition(targets, enchantment, retainTavernStats)
        )
    }

    /** 未实现机制明确留在注册信息中，不能当成空效果。 */
    fun unsupported(feature: String) {
        unsupported += feature
    }

    private fun add(id: AbilityId, kind: AbilityKindEnum, block: AbilityBuilder.() -> Unit) {
        abilities += AbilityBuilder(id, kind).apply(block).build()
    }

    /**
     * 根据当前声明生成不可变结果，后续修改构建器不会改变已生成的集合。
     */
    fun build() = CardRuleDefinition(cardId, tags, abilities, unsupported, races, tavernGoldenCardId, tavernTrinketDbfId,
        twinspellCopy = twinspellCopy, tavernSpellDbfId = tavernSpellDbfId, requiresBoardSpace = requiresBoardSpace)
}

/**
 * 声明能力的条件、目标及效果程序。
 */
@CardRulesDsl
class AbilityBuilder(private val id: AbilityId, private val kind: AbilityKindEnum) {
    private val targets = mutableListOf<TargetSpec>()
    private val effects = mutableListOf<Effect>()
    /**
     * 能力生效需要满足的条件。
     */
    var condition: RuleCondition = RuleCondition.Always
    /**
     * 能力监听的触发事件；未声明时为 null。
     */
    var trigger: TriggerSpec? = null
    private val memoryDefaults = linkedMapOf<String, Int>()
    private val memoryScopes = linkedMapOf<String, MemoryScopeEnum>()
    private var activeZones: Set<String> = setOf("PLAY")

    /**
     * 声明能力运行时的整数记忆。
     * @param key 本能力中的记忆名称。
     * @param initial 新实例或周期重置时的初值，不用于补写未知历史。
     * @param scope INSTANCE 随能力实例保留，TURN 在新回合重置。
     */
    fun memory(key: String, initial: Int, scope: MemoryScopeEnum = MemoryScopeEnum.INSTANCE) {
        memoryDefaults[key] = initial
        memoryScopes[key] = scope
    }

    /**
     * 设置能力可激活的区域集合，替换之前的声明；未调用时默认为战场 PLAY。
     */
    fun activeIn(vararg zones: String) {
        activeZones = zones.toSet()
    }

    /**
     * 设置能力可激活的区域集合，替换之前的声明；未调用时默认为战场 PLAY。
     */
    fun activeIn(zone: ZoneEnum, vararg zones: ZoneEnum) {
        activeZones = (listOf(zone) + zones).map { it.name }.toSet()
    }

    /** 限制当前实例的累计次数；在效果中显式增加对应记忆。 */
    fun limit(key: String, maximum: Int) {
        condition = RuleCondition.All(
            listOf(
                condition,
                RuleCondition.LessThan(IntValue.Memory(key), IntValue.Constant(maximum))
            )
        )
    }

    /**
     * 声明动作需要选择的目标，并返回可在效果中引用该选择的选择器。
     * @param key 目标槽名称，须与实际传入的选择一致。
     * @param candidates 可选目标的筛选规则。
     * @param minCount 最少目标数。
     * @param maxCount 最多目标数。
     * @param optionalWhenNoCandidates 无候选时是否允许不选目标；不是始终允许跳过选择。
     */
    fun target(
        key: String = "target",
        candidates: EntitySelector = EntitySelector.Characters(),
        minCount: Int = 1,
        maxCount: Int = 1,
        optionalWhenNoCandidates: Boolean = false,
    ): EntitySelector.Chosen = target(key, candidates, minCount, maxCount, optionalWhenNoCandidates, false)

    /**
     * 声明目标槽，并指定可用目标不足最少数量时的选择方式。
     * @param allowFewerWhenInsufficient 为 true 时必须选择所有剩余目标。
     */
    fun target(
        key: String = "target",
        candidates: EntitySelector = EntitySelector.Characters(),
        minCount: Int = 1,
        maxCount: Int = 1,
        optionalWhenNoCandidates: Boolean = false,
        allowFewerWhenInsufficient: Boolean,
    ): EntitySelector.Chosen {
        targets += TargetSpec(key, candidates, minCount, maxCount, optionalWhenNoCandidates, allowFewerWhenInsufficient)
        return EntitySelector.Chosen(key)
    }

    /**
     * 按声明顺序追加效果程序；这里只构建规则，不立即执行效果。
     */
    fun effect(block: EffectProgramBuilder.() -> Unit) {
        effects += effectProgram(block).effects
    }

    /**
     * 按原有顺序追加一个已构建程序中的效果。
     */
    fun program(program: EffectProgram) {
        effects += program.effects
    }

    /**
     * 根据当前声明生成不可变结果，后续修改构建器不会改变已生成的集合。
     */
    fun build() = AbilityDefinition(
        id, kind, targets, EffectProgram(effects), trigger, condition,
        memoryDefaults = memoryDefaults, activeZones = activeZones, memoryScopes = memoryScopes
    )
}

/**
 * 构建按声明顺序结算的效果程序，不执行模拟或游戏操作。
 */
fun effectProgram(block: EffectProgramBuilder.() -> Unit): EffectProgram =
    EffectProgramBuilder().apply(block).build()

/**
 * 按顺序构建模拟效果程序。
 */
@CardRulesDsl
class EffectProgramBuilder {
    private val effects = mutableListOf<Effect>()

    /**
     * 追加一个底层效果节点，供没有对应便捷函数的规则使用。
     */
    fun emit(effect: Effect) {
        effects += effect
    }

    /**
     * 将本能力的指定记忆设为 value；IntValue 在效果结算时求值。
     */
    fun setMemory(key: String, value: Int) = emit(Effect.SetMemory(key, IntValue.Constant(value)))

    /**
     * 将本能力的指定记忆设为 value；IntValue 在效果结算时求值。
     */
    fun setMemory(key: String, value: IntValue) = emit(Effect.SetMemory(key, value))

    /**
     * 将本能力的指定记忆增加 amount；默认增加一，IntValue 在结算时求值。
     */
    fun incrementMemory(key: String, amount: Int = 1) = emit(Effect.IncrementMemory(key, IntValue.Constant(amount)))

    /**
     * 将本能力的指定记忆增加 amount；默认增加一，IntValue 在结算时求值。
     */
    fun incrementMemory(key: String, amount: IntValue) = emit(Effect.IncrementMemory(key, amount))

    /**
     * 声明对目标造成伤害；amount 为每个目标的伤害值，kind 区分能力、法术或战斗伤害。
     */
    fun damage(targets: EntitySelector, amount: Int, kind: DamageKindEnum = DamageKindEnum.ABILITY) =
        emit(Effect.Damage(targets, amount, kind))

    /**
     * 声明对目标造成伤害；amount 为每个目标的伤害值，kind 区分能力、法术或战斗伤害。
     */
    fun damage(targets: EntitySelector, amount: IntValue, kind: DamageKindEnum = DamageKindEnum.ABILITY) =
        emit(Effect.Damage(targets, amount, kind))

    /**
     * 声明同批目标同时受到伤害；死亡和触发的顺序由模拟器统一结算。
     */
    fun damageSimultaneously(targets: EntitySelector, amount: Int, kind: DamageKindEnum = DamageKindEnum.ABILITY) =
        emit(Effect.Damage(targets, amount, kind, simultaneous = true))

    /**
     * 声明同批目标同时受到伤害；死亡和触发的顺序由模拟器统一结算。
     */
    fun damageSimultaneously(targets: EntitySelector, amount: IntValue, kind: DamageKindEnum = DamageKindEnum.ABILITY) =
        emit(Effect.Damage(targets, amount, kind, simultaneous = true))

    /**
     * 按声明顺序对不同目标同批造成伤害。目标与伤害量在批次开始时确定，所有伤害完成后处理触发和死亡。
     */
    fun damageBatch(vararg hits: Effect.Damage) = emit(Effect.DamageBatch(hits.asList()))

    /**
     * 声明连续伤害效果，直到死亡条件满足；每次伤害量为 amount。
     */
    fun damageUntilDeath(targets: EntitySelector, amount: Int, kind: DamageKindEnum = DamageKindEnum.ABILITY) =
        emit(Effect.DamageUntilDeath(targets, IntValue.Constant(amount), kind))

    /**
     * 声明恢复目标生命；amount 可为常量或结算时求值的表达式。
     */
    fun heal(targets: EntitySelector, amount: Int) = emit(Effect.Heal(targets, amount))

    /**
     * 声明恢复目标生命；amount 可为常量或结算时求值的表达式。
     */
    fun heal(targets: EntitySelector, amount: IntValue) = emit(Effect.Heal(targets, amount))

    /**
     * 声明将目标恢复至满血。
     */
    fun healFully(targets: EntitySelector) = emit(Effect.HealFully(targets))

    /**
     * 声明为目标增加护甲；amount 可为常量或结算时求值的表达式。
     */
    fun gainArmor(targets: EntitySelector, amount: Int) = emit(Effect.GainArmor(targets, amount))

    /**
     * 声明为目标增加护甲；amount 可为常量或结算时求值的表达式。
     */
    fun gainArmor(targets: EntitySelector, amount: IntValue) = emit(Effect.GainArmor(targets, amount))

    /**
     * 声明本回合获得的临时法力；side 默认为能力控制者一方。
     */
    fun temporaryMana(amount: Int, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.GainTemporaryMana(amount, side))
    /**
     * 在酒馆招募阶段为己方获得指定数量的铸币。
     */
    fun gainGold(amount: Int) = emit(Effect.GainGold(amount))
    /**
     * 根据结算时的表达式数值，在酒馆招募阶段为己方获得铸币。
     */
    fun gainGold(amount: IntValue) = emit(Effect.GainGold(amount))
    /**
     * 声明为指定一方增加永久法力水晶；empty 控制是否获得空水晶。
     */
    fun gainMana(amount: Int, empty: Boolean = false, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.GainMana(amount, empty, side))
    /**
     * 声明为指定一方增加永久法力水晶；数量在结算时求值。
     */
    fun gainMana(amount: IntValue, empty: Boolean = false, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.GainMana(amount, empty, side))
    /**
     * 声明复原已使用的法力水晶；amount 为 null 时复原全部。
     */
    fun refreshMana(amount: IntValue? = null, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.RefreshMana(amount, side))
    /**
     * 声明复原指定数量的已使用法力水晶。
     */
    fun refreshMana(amount: Int, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.RefreshMana(amount, side))
    /**
     * 声明从指定一方牌库抽取给定类型和数量的牌。
     */
    fun drawType(cardType: DrawCardTypeEnum, count: Int = 1, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.DrawType(cardType, count, side))

    /**
     * 将指定卡号的新卡加入一方手牌；count 为数量，手牌无空位时不生成实体。
     */
    fun addToHand(cardId: CardId, count: Int = 1, side: SideEnum = SideEnum.FRIENDLY) =
        emit(Effect.AddToHand(cardId, count, side))

    /**
     * 将 [count] 张指定编号的新牌洗入 [side] 的牌库。
     */
    fun shuffleIntoDeck(cardId: CardId, count: Int = 1, side: SideEnum = SideEnum.FRIENDLY) =
        emit(Effect.ShuffleIntoDeck(cardId, count, side))

    /**
     * 使 [side] 的玩家连续受到 [times] 轮疲劳伤害，双方的疲劳计数各自递增。
     * @param reward 控制者受到一次疲劳伤害后，按本次疲劳值结算的效果。
     */
    fun fatigue(side: SideEnum = SideEnum.FRIENDLY, times: Int = 1, reward: FatigueReward? = null) =
        emit(Effect.Fatigue(side, times, reward))

    /**
     * 声明指定一方抽取 count 张牌，默认我方抽一张。
     * @param afterDraw 每次成功入手后执行，可用 [Effect.Draw.DRAWN_CARD] 选中刚抽到的牌。
     */
    fun draw(
        count: Int = 1,
        side: SideEnum = SideEnum.FRIENDLY,
        afterDraw: (EffectProgramBuilder.() -> Unit)? = null,
    ) = emit(Effect.Draw(count, side, afterDraw?.let(::effectProgram) ?: EffectProgram.EMPTY))

    /**
     * 从指定一方牌库抽取一张满足 condition 的牌；无匹配时不抽牌。
     * @param discover 为 true 时从候选中发现一张，否则随机抽取。
     * @param costRank 仅在符合条件的最低费或最高费牌中抽取，省略时不按费用排序。
     * @param deckSide 提供卡牌的牌库所属阵营，默认使用抽牌方自己的牌库。
     * @param afterDraw 仅在牌进入手牌时执行。可用 [Effect.DrawFiltered.DRAWN_CARD] 引用该牌。
     */
    fun drawFiltered(
        condition: RuleCondition,
        side: SideEnum = SideEnum.FRIENDLY,
        discover: Boolean = false,
        costRank: DrawCostRankEnum? = null,
        deckSide: SideEnum = side,
        afterDraw: (EffectProgramBuilder.() -> Unit)? = null,
    ) = emit(Effect.DrawFiltered(condition, side, afterDraw?.let(::effectProgram) ?: EffectProgram.EMPTY, discover, costRank, deckSide))

    /**
     * 声明消灭目标；simultaneous 为 true 时按同批死亡处理。
     */
    fun destroy(targets: EntitySelector, simultaneous: Boolean = false) = emit(Effect.Destroy(targets, simultaneous))

    /**
     * 声明召唤指定卡号的实体。
     * @param side 召唤到哪一方。
     * @param position 零基插入位置；null 表示未指定，IntValue 在结算时求值。
     * @param count 召唤数量。
     */
    fun summon(cardId: CardId, side: SideEnum = SideEnum.FRIENDLY, position: IntValue? = null, count: Int = 1) =
        emit(Effect.Summon(cardId, side, position, count))

    /**
     * 声明召唤指定卡号的实体。
     * @param side 召唤到哪一方。
     * @param position 零基插入位置；null 表示未指定，IntValue 在结算时求值。
     * @param count 召唤数量。
     */
    fun summon(cardId: CardId, side: SideEnum = SideEnum.FRIENDLY, position: Int, count: Int = 1) =
        emit(Effect.Summon(cardId, side, position, count))

    /**
     * 为指定一方直接装备一把新生成的武器，保留手牌并结算被替换武器的亡语。
     */
    fun equipWeapon(cardId: CardId, side: SideEnum = SideEnum.FRIENDLY) = emit(Effect.EquipWeapon(cardId, side))

    /**
     * 为目标附加指定附魔定义。
     */
    fun enchant(targets: EntitySelector, definition: EnchantmentDefinition) = emit(Effect.Enchant(targets, definition))

    /**
     * 将选中随从的攻击力设为给定值，持续光环在其上叠加。
     */
    fun setAttack(targets: EntitySelector, value: Int) = emit(Effect.SetAttack(targets, value))

    /**
     * 将选中随从的生命值设为给定值并清除伤害，持续光环在其上叠加。
     */
    fun setHealth(targets: EntitySelector, value: Int) = emit(Effect.SetHealth(targets, value))

    /**
     * 选择一次随从，同时设置攻击力与生命值。已有伤害清零，持续光环在赋值后叠加。
     */
    fun setStats(targets: EntitySelector, attack: Int, health: Int) = emit(Effect.SetStats(targets, attack, health))

    /**
     * 同时互换各选中随从的当前攻击力和剩余生命值，清除已有伤害。
     */
    fun swapAttackHealth(targets: EntitySelector) = emit(Effect.SwapAttackHealth(targets))

    /**
     * 为目标授予能力，duration 指定持续时间。
     */
    fun grant(
        targets: EntitySelector,
        ability: AbilityDefinition,
        duration: EffectDurationEnum = EffectDurationEnum.PERMANENT
    ) =
        emit(Effect.GrantAbility(targets, ability, duration))

    /**
     * 声明沉默目标，由模拟器移除可被沉默的能力和附魔。
     */
    fun silence(targets: EntitySelector) = emit(Effect.Silence(targets))

    /**
     * 按获得顺序触发目标随从当前生效的亡语，包含附魔授予的亡语。
     */
    fun triggerDeathrattles(targets: EntitySelector) = emit(Effect.TriggerDeathrattles(targets))

    /**
     * 将目标返回其当前控制者的手牌。成功回手并重置后施加可选附魔，手牌已满时按模拟规则处理离场。
     */
    fun returnToHand(targets: EntitySelector, handEnchantment: EnchantmentDefinition? = null) =
        emit(Effect.ReturnToHand(targets, handEnchantment))

    /**
     * 将目标变形为指定卡号的实体。
     */
    fun transform(targets: EntitySelector, cardId: CardId) = emit(Effect.Transform(targets, cardId))

    /**
     * 声明复制目标；kind 区分基础卡牌复制和当前实体复制，side 指定接收方。
     */
    fun copy(
        target: EntitySelector,
        side: SideEnum = SideEnum.FRIENDLY,
        kind: CopyKindEnum = CopyKindEnum.CURRENT_ENTITY,
        position: IntValue? = null
    ) =
        emit(Effect.Copy(target, side, kind, position))

    /**
     * 声明将目标的控制权交给指定一方。
     */
    fun changeController(targets: EntitySelector, side: SideEnum) = emit(Effect.ChangeController(targets, side))

    /**
     * 根据 condition 选择要结算的程序；只传 block 时，条件不满足就不执行该程序。
     */
    fun conditional(condition: RuleCondition, block: EffectProgramBuilder.() -> Unit) =
        emit(Effect.Conditional(condition, effectProgram(block)))

    /**
     * 根据 condition 选择要结算的程序；只传 block 时，条件不满足就不执行该程序。
     */
    fun conditional(condition: RuleCondition, thenProgram: EffectProgram, elseProgram: EffectProgram) =
        emit(Effect.Conditional(condition, thenProgram, elseProgram))

    /**
     * 重复结算 block 生成的程序；times 为次数，IntValue 在结算时求值。
     */
    fun repeat(times: Int, block: EffectProgramBuilder.() -> Unit) =
        emit(Effect.Repeat(IntValue.Constant(times), effectProgram(block)))

    /**
     * 重复结算 block 生成的程序；times 为次数，IntValue 在结算时求值。
     */
    fun repeat(times: IntValue, block: EffectProgramBuilder.() -> Unit) =
        emit(Effect.Repeat(times, effectProgram(block)))

    /**
     * 声明带权重的随机分支；是否自动采样由 SimulationOptions.randomMode 决定。
     */
    fun randomChoice(block: RandomChoiceBuilder.() -> Unit) =
        emit(Effect.RandomChoice(RandomChoiceBuilder().apply(block).build()))

    /**
     * 声明模拟结算中的选项请求；key 用于恢复该选择，不会直接操作真实游戏的选择面板。
     */
    fun choose(key: String, block: ChoiceBuilder.() -> Unit) =
        emit(Effect.Choose(key, ChoiceBuilder().apply(block).build()))

    /**
     * 声明来源对目标序列发动攻击；randomOrder 决定是否随机排列目标。
     */
    fun forcedAttacks(attacker: EntitySelector, targets: EntitySelector, randomOrder: Boolean = true) =
        emit(Effect.ForcedAttackSequence(attacker, targets, randomOrder))

    /**
     * 进入此效果时选定一组目标，并在 block 内通过传入的 Chosen 引用它们；同名外层绑定会被遮蔽。
     */
    fun bindTargets(key: String, targets: EntitySelector, block: EffectProgramBuilder.(EntitySelector.Chosen) -> Unit) =
        emit(Effect.BindTargets(key, targets, effectProgram { block(EntitySelector.Chosen(key)) }))

    /**
     * 通过只读能力上下文计算效果程序；回调应只返回规则，不操作真实游戏或外部可变状态。
     */
    fun compute(computation: EffectComputation) = emit(Effect.Compute(computation))

    /**
     * 明确记录未实现的机制；模拟器遇到它应报告不支持，而不是当作无效果。
     */
    fun unsupported(feature: String) = emit(Effect.Unsupported(feature))

    /**
     * 根据当前声明生成不可变结果，后续修改构建器不会改变已生成的集合。
     */
    fun build() = EffectProgram(effects)
}
