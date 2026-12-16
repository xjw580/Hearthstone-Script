package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.DrawCostRankEnum
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.RandomSpellFilter
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.WeaponDestructionRewardEnum

/**
 * 卡牌描述语法树
 * @author 肖嘉威
 * @date 2026/11/5 23:02
 */
internal data class CardSyntax(
    val keywords: Map<String, Int>,
    val abilities: List<AbilitySyntax>,
    val auras: List<AuraSyntax> = emptyList(),
    val overload: Int? = null,
    val allMinionTypes: Boolean = false,
    val sellValue: Int? = null,
    val spellcraftBody: List<String>? = null,
    val heroPowerUsesPerTurn: Int? = null,
    val corruptUpgrade: CorruptUpgrade? = null,
)

internal data class AuraSyntax(
    val target: TargetSyntax, val stats: Map<String, Int>, val condition: RuleCondition = RuleCondition.Always,
    val activeZone: String = "PLAY",
    val multiplier: IntValue? = null,
)

internal data class AbilitySyntax(
    val kind: String,
    val effects: List<EffectSyntax>,
    val event: String? = null,
    val condition: RuleCondition? = null,
    val attackTiming: AttackTimingEnum? = null,
    val consumedKeyword: String? = null,
    val secret: Boolean = false,
    val resolutionCondition: RuleCondition = RuleCondition.Always,
    val triggeredByControllerPlay: Boolean = false,
    val whileDormant: Boolean = false,
    val whileInHand: Boolean = false,
    val avengeCount: IntValue? = null,
) {
    val triggerCondition: String? get() = condition?.source()
}

internal enum class AttackTimingEnum { BEFORE, AFTER, UNSPECIFIED }

internal data class TriggerSyntax(
    val event: String,
    val condition: RuleCondition,
    val attackTiming: AttackTimingEnum? = null,
    val triggeredByControllerPlay: Boolean = false,
)

internal enum class TextSideEnum { FRIENDLY, ENEMY, ANY }
internal enum class TargetTypeEnum { CARD, SPELL, MINION, LOCATION, MINION_OR_LOCATION, CHARACTER, HERO, WEAPON, SELF, CONTROLLER, EVENT_TARGET, EVENT_SOURCE, SECRET, DRAWN_CARD, DISCOVERED_CARD, GAINED_CARD, SPELL_TARGET }
internal val receivedHandCardTargets = setOf(TargetTypeEnum.DRAWN_CARD, TargetTypeEnum.DISCOVERED_CARD, TargetTypeEnum.GAINED_CARD)
internal enum class TargetModeEnum { ALL, CHOSEN, RANDOM, LEFTMOST, RIGHTMOST }
internal enum class StatComparisonEnum { LESS, AT_MOST, GREATER, AT_LEAST, EQUAL, EVEN }
internal enum class AssignedStatsEnum { ATTACK, HEALTH, ATTACK_AND_HEALTH }
internal data class StatFilterSyntax(val stat: String, val comparison: StatComparisonEnum, val value: Int)

internal sealed interface DrawFilterSyntax {
    data object AnyCard : DrawFilterSyntax
    data class Type(val type: CardTypeEnum) : DrawFilterSyntax
    data class Race(val race: CardRaceEnum) : DrawFilterSyntax
    data class Keyword(val tag: String) : DrawFilterSyntax
    data class School(val school: Int) : DrawFilterSyntax
    data class Stat(val filter: StatFilterSyntax) : DrawFilterSyntax
    data class All(val filters: List<DrawFilterSyntax>) : DrawFilterSyntax
    data class AnyOf(val filters: List<DrawFilterSyntax>) : DrawFilterSyntax
}

internal data class HandCardFilterSyntax(
    val type: String,
    val race: CardRaceEnum? = null,
    val school: Int? = null,
    val cost: StatFilterSyntax? = null,
)

internal data class TargetSyntax(
    val type: TargetTypeEnum,
    val side: TextSideEnum = TextSideEnum.ANY,
    val mode: TargetModeEnum = TargetModeEnum.ALL,
    val count: Int = 1,
    val other: Boolean = false,
    val damaged: Boolean = false,
    val zones: Set<String> = setOf("PLAY"),
    val keywords: Set<String> = emptySet(),
    val excluded: TargetSyntax? = null,
    val adjacentTo: TargetSyntax? = null,
    val positionOffsets: IntRange? = null,
    val includeCenter: Boolean = false,
    val statFilters: List<StatFilterSyntax> = emptyList(),
    val race: CardRaceEnum? = null,
    val excludeDormantAndUntouchable: Boolean = false,
    val excludedRace: CardRaceEnum? = null,
    val frozen: Boolean? = null,
    val noRace: Boolean = false,
    val inTavern: Boolean = false,
    val excludedCardName: String? = null,
    val condition: RuleCondition = RuleCondition.Always,
)

internal val minionRaces = mapOf(
    "野兽" to CardRaceEnum.BEAST, "恶魔" to CardRaceEnum.DEMON, "龙" to CardRaceEnum.DRAGON,
    "元素" to CardRaceEnum.ELEMENTAL, "机械" to CardRaceEnum.MECHANICAL, "鱼人" to CardRaceEnum.MURLOC,
    "海盗" to CardRaceEnum.PIRATE, "图腾" to CardRaceEnum.TOTEM, "亡灵" to CardRaceEnum.UNDEAD,
    "纳迦" to CardRaceEnum.NAGA, "野猪人" to CardRaceEnum.QUILBOAR, "德莱尼" to CardRaceEnum.DRAENEI,
)

internal val constructedClassIds = mapOf(
    "死亡骑士" to 1, "德鲁伊" to 2, "猎人" to 3, "法师" to 4, "圣骑士" to 5, "牧师" to 6,
    "潜行者" to 7, "萨满祭司" to 8, "术士" to 9, "战士" to 10, "中立" to 12, "恶魔猎手" to 14,
)

/**
 * 不通过受伤、攻击或复生消耗的关键字，各来源独立保留持续时间。
 */
internal val nonConsumableKeywordTags = setOf(
    "TAUNT", "RUSH", "CHARGE", "WINDFURY", "MEGA_WINDFURY", "POISONOUS", "LIFESTEAL", "IMMUNE", "ELUSIVE", "CLEAVE",
    "KEYWORD_RESILIENT",
)

/**
 * 生成关键字存在条件；数值关键字保留正数判断，其余状态不改变原有语义。
 */
internal fun keywordCondition(tag: String, reference: EntitySelector = EntitySelector.Self): RuleCondition =
    if (tag in nonConsumableKeywordTags || tag in setOf("OVERLOAD", "SPELLPOWER", "DEATHRATTLE"))
        RuleCondition.GreaterThan(IntValue.Tag(reference, tag), IntValue.Constant(0))
    else RuleCondition.HasTag(reference, tag, "1")

internal val cardKeywordTags = mapOf(
    "嘲讽" to "TAUNT", "圣盾" to "DIVINE_SHIELD", "潜行" to "STEALTH", "坚韧" to "KEYWORD_RESILIENT",
    "冲锋" to "CHARGE", "突袭" to "RUSH", "风怒" to "WINDFURY",
    "超级风怒" to "MEGA_WINDFURY", "剧毒" to "POISONOUS", "烈毒" to "VENOMOUS", "吸血" to "LIFESTEAL",
    "法术伤害" to "SPELLPOWER", "无法攻击" to "CANT_ATTACK", "FROZEN" to "FROZEN", "扰魔" to "ELUSIVE", "免疫" to "IMMUNE",
    "战吼" to "BATTLECRY", "亡语" to "DEATHRATTLE",
    "过载" to "OVERLOAD", "复生" to "REBORN", "回响" to "ECHO",
)

internal val grantedCardKeywordTags = cardKeywordTags + ("顺劈" to "CLEAVE")

internal val printedCardKeywordTags = grantedCardKeywordTags + mapOf(
    "磁力" to "MAGNETIC",
    "奥秘" to "SECRET",
    "已锻造" to "FORGED",
    "进击" to "BACON_RALLY",
    "已注能" to "INFUSED",
    "已腐蚀" to "CORRUPTED_CARD",
    "抽到时施放" to "CASTS_WHEN_DRAWN",
    "攻击时免疫" to "IMMUNE_WHILE_ATTACKING", "无法攻击英雄" to "CANT_ATTACK_HEROES",
)

internal data class CardReferenceSpec(
    val name: String, val attack: Int?, val health: Int?, val keywords: Set<String>,
    val requiresRelatedCard: Boolean = false,
    val allMinionTypes: Boolean = false,
    val bloodGemKeyword: String? = null,
    val printedAbility: String? = null,
    val races: Set<CardRaceEnum> = emptySet(),
    val mount: Boolean = false,
    val dormantTurns: Int? = null,
)

internal data class ChoiceBranchSyntax(val label: String, val effects: List<EffectSyntax>)

internal sealed interface FatigueRewardSyntax {
    data object GainStats : FatigueRewardSyntax
    data object DamageEnemies : FatigueRewardSyntax
    data class Summon(val minion: CardReferenceSpec) : FatigueRewardSyntax
}

internal sealed interface AmountSyntax {
    data object FriendlyHandSize : AmountSyntax
    data object EventAmount : AmountSyntax
    data object SpentMana : AmountSyntax
    data class Constant(val value: Int) : AmountSyntax
    data class Attribute(val target: TargetSyntax, val name: String) : AmountSyntax
    data class CurrentHealth(val target: TargetSyntax) : AmountSyntax
    data class Multiply(val left: AmountSyntax, val right: AmountSyntax) : AmountSyntax
}

internal sealed interface EffectSyntax {
    data class NextCardCost(val filter: RuleCondition, val adjustment: Int, val uses: Int, val temporary: Boolean) : EffectSyntax
    data class PermanentTavernGain(val effects: List<EffectSyntax>) : EffectSyntax
    data class UntilNextRecruit(val effects: List<EffectSyntax>) : EffectSyntax
    data class CastDeepBlues(val target: TargetSyntax) : EffectSyntax
    data class BuffPerSpellsCast(val target: TargetSyntax, val interval: Int) : EffectSyntax
    data class ScriptStatBuff(
        val target: TargetSyntax, val attack: IntValue?, val health: IntValue?, val temporary: Boolean,
        val multiplier: IntValue? = null,
    ) : EffectSyntax
    data class Damage(val target: TargetSyntax, val amount: AmountSyntax, val fixed: Boolean = false) : EffectSyntax {
        constructor(target: TargetSyntax, amount: Int) : this(target, AmountSyntax.Constant(amount))
    }
    data class DamageIfPresent(val presence: TargetSyntax, val base: Damage, val replacement: Int) : EffectSyntax
    data class DamageWithHero(val hit: Damage, val hero: TextSideEnum) : EffectSyntax
    data class DamageRange(val target: TargetSyntax, val minimum: Int, val maximum: Int) : EffectSyntax
    data class DamageWithAdjacent(val center: TargetSyntax, val amount: AmountSyntax, val adjacentAmount: AmountSyntax) : EffectSyntax
    data class SplitDamage(val targets: TargetSyntax, val amount: AmountSyntax) : EffectSyntax
    data class Heal(val target: TargetSyntax, val amount: AmountSyntax) : EffectSyntax {
        constructor(target: TargetSyntax, amount: Int) : this(target, AmountSyntax.Constant(amount))
    }
    data class HealFully(val target: TargetSyntax) : EffectSyntax
    data object RewindHeroDamage : EffectSyntax
    data class Draw(val count: Int, val side: TextSideEnum, val afterDraw: List<EffectSyntax> = emptyList()) : EffectSyntax
    data class GainRandomCard(val count: Int, val cardType: CardTypeEnum?, val cardClass: Int?, val school: Int?,
        val race: CardRaceEnum?, val cost: Int?, val legendary: Boolean, val afterGain: List<EffectSyntax>) : EffectSyntax
    data object DrawToOpponentHandSize : EffectSyntax
    data class GainLackeys(val count: IntValue) : EffectSyntax
    data class ShuffleIntoDeck(val card: CardReferenceSpec, val count: Int, val side: TextSideEnum, val whenDrawn: EffectSyntax? = null) : EffectSyntax
    data class Fatigue(val side: TextSideEnum, val times: Int = 1, val reward: FatigueRewardSyntax? = null) : EffectSyntax
    data class GainInvocations(val randomCount: IntValue?) : EffectSyntax
    data class AddToHand(val card: CardReferenceSpec, val cardType: String?, val count: IntValue, val side: TextSideEnum) :
        EffectSyntax

    data class DrawFiltered(
        val condition: DrawFilterSyntax, val side: TextSideEnum, val afterDraw: List<EffectSyntax> = emptyList(),
        val discover: Boolean = false, val costRank: DrawCostRankEnum? = null, val deckSide: TextSideEnum = side,
    ) : EffectSyntax
    data class DiscoverDeckCopy(val condition: DrawFilterSyntax) : EffectSyntax
    data class Armor(val amount: AmountSyntax, val target: TargetSyntax = TargetSyntax(TargetTypeEnum.HERO, TextSideEnum.FRIENDLY)) : EffectSyntax {
        constructor(amount: Int) : this(AmountSyntax.Constant(amount))
    }
    data class TemporaryMana(val amount: Int, val side: TextSideEnum = TextSideEnum.FRIENDLY) : EffectSyntax
    data class ArmorForKills(val targets: TargetSyntax, val damage: AmountSyntax?, val armorPerMinion: Int) : EffectSyntax
    data class SpendArmorForDamage(val target: TargetSyntax, val armorCost: Int? = null, val damagePerArmor: Int = 1) : EffectSyntax
    data class SetArmor(val amount: Int, val side: TextSideEnum = TextSideEnum.FRIENDLY) : EffectSyntax
    data class ConvertHealthToArmor(val healthToKeep: Int, val maximumAmount: Int? = null) : EffectSyntax
    data class RefreshTavern(val extraSpells: Int, val discount: Int) : EffectSyntax
    data class GainFreeRefreshes(val count: IntValue) : EffectSyntax
    data class GainRandomTavernCard(
        val count: IntValue, val cardType: CardTypeEnum, val tier: IntValue?, val race: CardRaceEnum?, val requiredKeyword: String?,
        val currentTierOnly: Boolean, val grantsMinionStats: Boolean = false,
    ) : EffectSyntax
    data class StealTavernCard(val highestTier: Boolean) : EffectSyntax
    data class ConsumeTavernMinion(val consumer: TargetSyntax, val multiplier: Int, val highestHealth: Boolean) : EffectSyntax
    data class StealRandomTavernMinion(val race: CardRaceEnum?) : EffectSyntax
    data class GainGold(val amount: IntValue, val afterRecruits: Int = 0) : EffectSyntax
    data class RaiseTavernGoldCap(val amount: IntValue) : EffectSyntax
    data class IncreaseBloodGems(val attack: IntValue, val health: IntValue) : EffectSyntax
    data class IncreaseTavernMinionStats(val race: CardRaceEnum?, val attack: IntValue, val health: IntValue) : EffectSyntax
    data class IncreaseTavernSpellStats(val attack: IntValue, val health: IntValue) : EffectSyntax
    data class PlayBloodGems(val target: TargetSyntax, val count: IntValue) : EffectSyntax
    data class AttackBuff(val target: TargetSyntax, val amount: AmountSyntax) : EffectSyntax
    data class GainMana(val amount: Int, val empty: Boolean, val side: TextSideEnum) : EffectSyntax
    data class RefreshMana(val amount: Int?, val side: TextSideEnum = TextSideEnum.FRIENDLY) : EffectSyntax
    data class DestroyAndReplaceMinion(val target: TargetSyntax, val count: Int) : EffectSyntax
    data class Destroy(val target: TargetSyntax, val condition: RuleCondition = RuleCondition.Always) : EffectSyntax
    data class DiscardRandom(val count: Int, val cards: TargetSyntax, val summonAtCost: Boolean = false) : EffectSyntax
    data class CopyLastTavernSpell(val count: IntValue) : EffectSyntax
    data class DestroyWeapon(val target: TargetSyntax, val reward: WeaponDestructionRewardEnum) : EffectSyntax
    data class LoseDurability(val target: TargetSyntax, val amount: Int) : EffectSyntax
    data class GainStatsPerTarget(val targets: TargetSyntax, val attack: Int?, val health: Int?) : EffectSyntax
    data class RepeatPerTarget(val targets: TargetSyntax, val effect: EffectSyntax) : EffectSyntax
    data class TakeControl(val target: TargetSyntax, val recipient: TextSideEnum = TextSideEnum.FRIENDLY) : EffectSyntax
    data class ForcedAttacks(val attacker: TargetSyntax, val targets: TargetSyntax) : EffectSyntax
    data class ReturnToHand(val target: TargetSyntax, val costChange: Int = 0) : EffectSyntax
    data class Silence(val target: TargetSyntax) : EffectSyntax
    data class TriggerTavernBattlecry(val target: TargetSyntax) : EffectSyntax
    data class TriggerDeathrattles(val target: TargetSyntax) : EffectSyntax
    data class Buff(val target: TargetSyntax, val stats: Map<String, Int>, val temporary: Boolean) : EffectSyntax
    data class SetStat(
        val target: TargetSyntax,
        val stats: AssignedStatsEnum,
        val value: Int,
        val pairedHealth: Int = value
    ) : EffectSyntax

    data class SwapAttackHealth(val target: TargetSyntax) : EffectSyntax
    data class DoubleHealth(val target: TargetSyntax) : EffectSyntax
    data class DoubleAttack(val target: TargetSyntax) : EffectSyntax
    data class Keyword(val target: TargetSyntax, val name: String, val temporary: Boolean = false) : EffectSyntax
    data class GrantDeathrattle(val target: TargetSyntax, val effects: List<EffectSyntax>) : EffectSyntax
    data class BindTargets(val target: TargetSyntax, val effects: List<EffectSyntax>) : EffectSyntax
    data class Conditional(val target: TargetSyntax, val alive: Boolean, val effects: List<EffectSyntax>) : EffectSyntax
    data class RaceConditional(
        val target: TargetSyntax, val race: CardRaceEnum, val effects: List<EffectSyntax>,
        val friendlyOnly: Boolean = false, val otherwise: List<EffectSyntax> = emptyList(),
    ) : EffectSyntax
    data class CountConditional(val target: TargetSyntax, val minimum: Int, val negated: Boolean, val effects: List<EffectSyntax>) : EffectSyntax
    data class TavernGoldConditional(val effects: List<EffectSyntax>) : EffectSyntax
    data class TurnConditional(val ownTurn: Boolean, val effects: List<EffectSyntax>) : EffectSyntax
    data class ArmorHistoryConditional(
        val gainsOnly: Boolean, val effects: List<EffectSyntax>, val otherwise: List<EffectSyntax> = emptyList(),
    ) : EffectSyntax
    data class StatConditional(val target: TargetSyntax, val filter: StatFilterSyntax, val effects: List<EffectSyntax>) : EffectSyntax
    data class PresenceConditional(val target: TargetSyntax, val absent: Boolean, val effects: List<EffectSyntax>) : EffectSyntax
    data class HandPresenceConditional(val cards: List<HandCardFilterSyntax>, val effects: List<EffectSyntax>) : EffectSyntax
    data class NoMinionsInDeckConditional(val recipients: RuleCondition, val effect: EffectSyntax) : EffectSyntax
    data class EmptyHandConditional(val side: TextSideEnum, val effects: List<EffectSyntax>) : EffectSyntax
    data object ResummonBearer : EffectSyntax
    data object SelfCopy : EffectSyntax
    data object RecruitSelfFromDeck : EffectSyntax
    data class TransformTavernMinions(val target: TargetSyntax) : EffectSyntax
    data object MakeRandomTavernMinionGolden : EffectSyntax
    data class AddMatchingTavernMinion(val target: TargetSyntax, val count: Int) : EffectSyntax
    data class GainTavernCopy(val target: TargetSyntax, val count: Int) : EffectSyntax
    data class CopyTarget(val target: TargetSyntax, val count: Int) : EffectSyntax
    data class RecruitMinion(
        val count: Int,
        val condition: RuleCondition,
        val fromHand: Boolean = false,
        val name: String? = null,
    ) : EffectSyntax
    data class Summon(
        val minion: CardReferenceSpec,
        val count: Int,
        val side: TextSideEnum = TextSideEnum.FRIENDLY,
        val diesAtTurnEnd: Boolean = false
    ) : EffectSyntax

    data class CastDeckSpell(val secretOnly: Boolean = false, val discover: Boolean = false) : EffectSyntax
    data class CastRandomSpell(val cost: IntValue? = null, val filter: RandomSpellFilter = RandomSpellFilter(), val count: Int = 1) : EffectSyntax
    data class SpendAllMana(val effect: EffectSyntax) : EffectSyntax
    data class SpendManaForSummon(val minion: CardReferenceSpec? = null) : EffectSyntax
    data class SummonRandomMinion(
        val cost: Int?,
        val race: CardRaceEnum? = null,
        val count: Int = 1,
        val legendary: Boolean = false,
        val costRange: IntRange? = null,
        val keyword: String? = null,
        val costValue: IntValue? = null,
        val printedCostOf: TargetSyntax? = null,
    ) : EffectSyntax
    data class SummonTotem(val choose: Boolean) : EffectSyntax
    data class SummonCompanion(val race: CardRaceEnum, val choose: Boolean = false, val extraDistinctIf: RuleCondition? = null) : EffectSyntax
    data object SummonAllAnimalCompanions : EffectSyntax
    data class SummonDormantSeed(val name: String, val count: Int) : EffectSyntax
    data class EquipWeapon(val weapon: CardReferenceSpec) : EffectSyntax
    data class DestroyExceptRandom(val targets: TargetSyntax) : EffectSyntax
    data class Transform(
        val target: TargetSyntax,
        val minion: CardReferenceSpec,
        val alternative: CardReferenceSpec? = null
    ) : EffectSyntax

    data class Evolve(val target: TargetSyntax, val costChange: Int) : EffectSyntax
    data class Repeat(val count: Int, val effect: EffectSyntax) : EffectSyntax
    data class RepeatEffects(val count: IntValue, val effects: List<EffectSyntax>) : EffectSyntax
    data class DamageUntilDeath(val damage: Damage) : EffectSyntax
    data class Choose(val branches: List<ChoiceBranchSyntax>) : EffectSyntax
    data class Select(val target: TargetSyntax) : EffectSyntax
    data class Discover(
        val count: Int, val cardType: String?, val keywords: Set<String>, val cost: Int? = null,
        val race: CardRaceEnum? = null, val school: Int? = null, val cardClass: Int? = null,
        val afterDiscover: List<EffectSyntax> = emptyList(),
        val lackey: Boolean = false,
        val legendary: Boolean = false,
        val classFilter: String? = null,
    ) : EffectSyntax
    data class DiscoverCurrentTier(val count: IntValue) : EffectSyntax
    data class DiscoverTavernSpell(val count: IntValue, val upToTier: Boolean) : EffectSyntax
    data class DiscoverTier(val tier: Int?, val count: Int) : EffectSyntax
}

internal class CardSyntaxException(val token: CardToken, message: String) : RuntimeException(message)
