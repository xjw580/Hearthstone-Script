package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.SideEnum
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 将规则选择器、条件与数值表达式写成 Kotlin 源码。
 * @author 肖嘉威
 * @date 2026/11/18 11:58
 */
internal fun EntitySelector.source(): String = when (this) {
    is EntitySelector.HighestHealth -> "EntitySelector.HighestHealth(${candidates.source()})"
    EntitySelector.Self -> "EntitySelector.Self"
    EntitySelector.Controller -> "EntitySelector.Controller"
    EntitySelector.EventSource -> "EntitySelector.EventSource"
    EntitySelector.EventTarget -> "EntitySelector.EventTarget"
    EntitySelector.SpellTarget -> "EntitySelector.SpellTarget"
    is EntitySelector.Ref -> when (val entity = ref) {
        is SimEntityRef.Observed -> "EntitySelector.Ref(SimEntityRef.Observed(${entity.entityId}))"
        is SimEntityRef.Generated -> "EntitySelector.Ref(SimEntityRef.Generated(${entity.id}L))"
    }

    is EntitySelector.Chosen -> "EntitySelector.Chosen(${kotlinString(key)})"
    is EntitySelector.Hero -> "EntitySelector.Hero(SideEnum.$side)"
    is EntitySelector.Minions -> if (side == SideEnum.ANY) "EntitySelector.Minions()" else "EntitySelector.Minions(SideEnum.$side)"
    EntitySelector.TavernMinions -> "EntitySelector.TavernMinions"
    EntitySelector.TavernBattlecryBuyButtons -> "EntitySelector.TavernBattlecryBuyButtons"
    EntitySelector.TavernSpellBuyButtons -> "EntitySelector.TavernSpellBuyButtons"
    EntitySelector.TavernStatSpellBuyButtons -> "EntitySelector.TavernStatSpellBuyButtons"
    EntitySelector.TavernStatSpellsInHand -> "EntitySelector.TavernStatSpellsInHand"
    EntitySelector.TavernMinionsWithGoldenForm -> "EntitySelector.TavernMinionsWithGoldenForm"
    is EntitySelector.Characters -> if (side == SideEnum.ANY) "EntitySelector.Characters()" else "EntitySelector.Characters(SideEnum.$side)"
    is EntitySelector.Adjacent -> "EntitySelector.Adjacent(${center.source()}${if (includeCenter) ", includeCenter = true" else ""})"
    is EntitySelector.RelativePositions -> "EntitySelector.RelativePositions(${center.source()}, ${offsets.first}..${offsets.last})"
    is EntitySelector.Edge -> "EntitySelector.Edge(${candidates.source()}, rightmost = $rightmost)"
    is EntitySelector.InZone -> "EntitySelector.InZone(${kotlinString(zone)}, SideEnum.$side)"
    is EntitySelector.Filtered -> "EntitySelector.Filtered(${candidates.source()}, ${condition.source()})"
    is EntitySelector.Conditional -> "EntitySelector.Conditional(${condition.source()}, ${candidates.source()})"
    is EntitySelector.Except -> "EntitySelector.Except(${candidates.source()}, ${excluded.source()})"
    is EntitySelector.Random -> {
        val arguments = buildList {
            add(candidates.source())
            add("count = $count")
            if (!distinct) add("distinct = false")
        }
        "EntitySelector.Random(${arguments.joinToString()})"
    }
}

internal fun IntValue.source(): String = when (this) {
    IntValue.ManaAfterActionCost -> "IntValue.ManaAfterActionCost"
    IntValue.SpentMana -> "IntValue.SpentMana"
    IntValue.EventAmount -> "IntValue.EventAmount"
    is IntValue.LastKnownTargetTag -> "IntValue.LastKnownTargetTag(${kotlinString(name)})"
    IntValue.CurrentTavernTier -> "IntValue.CurrentTavernTier"
    IntValue.WarbandBonusKeywordCount -> "IntValue.WarbandBonusKeywordCount"
    IntValue.OtherAutomatonsSummoned -> "IntValue.OtherAutomatonsSummoned"
    IntValue.AvailableTavernGold -> "IntValue.AvailableTavernGold"
    IntValue.DeathrattleSummonPosition -> "IntValue.DeathrattleSummonPosition"
    is IntValue.Constant -> "IntValue.Constant($value)"
    is IntValue.Memory -> "IntValue.Memory(${kotlinString(key)})"
    is IntValue.Tag -> "IntValue.Tag(${target.source()}, ${kotlinString(name)})"
    is IntValue.Count -> "IntValue.Count(${targets.source()})"
    is IntValue.Add -> "IntValue.Add(${left.source()}, ${right.source()})"
    is IntValue.Multiply -> "IntValue.Multiply(${left.source()}, ${right.source()})"
    is IntValue.Remainder -> "IntValue.Remainder(${value.source()}, $divisor)"
}

internal fun RuleCondition.source(): String = when (this) {
    RuleCondition.ControllerIsEventSource -> "RuleCondition.ControllerIsEventSource"
    RuleCondition.EventTargetIsFriendly -> "RuleCondition.EventTargetIsFriendly"
    RuleCondition.FriendlySpellCastOnSelf -> "RuleCondition.FriendlySpellCastOnSelf"
    is RuleCondition.FriendlyCardPlayedAtMostTier -> "RuleCondition.FriendlyCardPlayedAtMostTier(${tier.source()})"
    RuleCondition.AnotherFriendlyMinionPlayed -> "RuleCondition.AnotherFriendlyMinionPlayed"
    RuleCondition.FriendlyDeathrattleMinionDied -> "RuleCondition.FriendlyDeathrattleMinionDied"
    is RuleCondition.ExcessSummonHasRace -> "RuleCondition.ExcessSummonHasRace(CardRaceEnum.${race.name})"
    RuleCondition.Always -> "RuleCondition.Always"
    RuleCondition.NoMinionsInDeck -> "RuleCondition.NoMinionsInDeck"
    RuleCondition.SourceIsEventTarget -> "RuleCondition.SourceIsEventTarget"
    RuleCondition.EventIsTavernSpell -> "RuleCondition.EventIsTavernSpell"
    RuleCondition.InFriendlyRecruit -> "RuleCondition.InFriendlyRecruit"
    RuleCondition.EventTargetSurvivedDamage -> "RuleCondition.EventTargetSurvivedDamage"
    RuleCondition.SourceIsEventSource -> "RuleCondition.SourceIsEventSource"
    RuleCondition.Rally -> "RuleCondition.Rally"
    is RuleCondition.ArmorChangedThisTurn -> "RuleCondition.ArmorChangedThisTurn($gainsOnly)"
    is RuleCondition.ControllerTurn -> "RuleCondition.ControllerTurn($ownTurn)"
    is RuleCondition.InPlay -> if (requireAlive) "RuleCondition.InPlay(${target.source()}, requireAlive = true)"
        else "RuleCondition.InPlay(${target.source()})"
    is RuleCondition.CardIs -> "RuleCondition.CardIs(${target.source()}, ${kotlinString(cardId)})"
    is RuleCondition.HasTag -> "RuleCondition.HasTag(${target.source()}, ${kotlinString(tag)}, ${kotlinString(value)})"
    is RuleCondition.HasRace -> "RuleCondition.HasRace(${target.source()}, CardRaceEnum.${race.name})"
    is RuleCondition.HasNoRace -> "RuleCondition.HasNoRace(${target.source()})"
    is RuleCondition.GreaterThan -> "RuleCondition.GreaterThan(${left.source()}, ${right.source()})"
    is RuleCondition.LessThan -> "RuleCondition.LessThan(${left.source()}, ${right.source()})"
    is RuleCondition.Not -> "RuleCondition.Not(${condition.source()})"
    is RuleCondition.All -> "RuleCondition.All(listOf(${conditions.joinToString { it.source() }}))"
}

internal fun kotlinString(value: String): String = buildString {
    append('"')
    for (character in value) {
        when (character) {
            '\\', '"', '$' -> append('\\').append(character)
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (character.isISOControl()) {
                append("\\u").append(character.code.toString(16).padStart(4, '0'))
            } else append(character)
        }
    }
    append('"')
}
