package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import club.xiaojiawei.hs.sdk.cards.SideEnum

/**
 * 将卡牌描述中的候选范围和筛选条件转换为 SDK 规则。
 * @author 肖嘉威
 * @date 2026/11/18 11:57
 */
internal fun selector(target: TargetSyntax): EntitySelector {
    val side = SideEnum.valueOf(target.side.name)
    val zone = target.zones.single()
    var source = when (target.type) {
        TargetTypeEnum.CARD -> EntitySelector.InZone(zone, side)

        TargetTypeEnum.MINION -> if (target.inTavern) EntitySelector.TavernMinions else if (zone == "PLAY") EntitySelector.Minions(side)
        else EntitySelector.Filtered(
            EntitySelector.InZone(zone, side),
            RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", "MINION")
        )

        TargetTypeEnum.SPELL -> EntitySelector.Filtered(
            EntitySelector.InZone(zone, side), RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", "SPELL")
        )

        TargetTypeEnum.LOCATION -> EntitySelector.Filtered(
            EntitySelector.InZone("PLAY", side), RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", "LOCATION")
        )

        TargetTypeEnum.MINION_OR_LOCATION -> {
            val otherTypes = listOf("MINION", "LOCATION").map {
                RuleCondition.Not(RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", it))
            }
            EntitySelector.Filtered(EntitySelector.InZone("PLAY", side), RuleCondition.Not(RuleCondition.All(otherTypes)))
        }

        TargetTypeEnum.WEAPON -> EntitySelector.Filtered(
            EntitySelector.InZone(zone, side),
            RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", "WEAPON")
        )

        TargetTypeEnum.CHARACTER -> EntitySelector.Characters(side)
        TargetTypeEnum.HERO -> EntitySelector.Hero(side)
        TargetTypeEnum.SELF -> EntitySelector.Self
        TargetTypeEnum.CONTROLLER -> EntitySelector.Controller
        TargetTypeEnum.DRAWN_CARD -> Effect.Draw.DRAWN_CARD
        TargetTypeEnum.DISCOVERED_CARD -> Effect.DiscoverCard.DISCOVERED_CARD
        TargetTypeEnum.GAINED_CARD -> Effect.GainRandomCard.GAINED_CARD
        TargetTypeEnum.EVENT_TARGET -> EntitySelector.EventTarget
        TargetTypeEnum.SPELL_TARGET -> EntitySelector.SpellTarget
        TargetTypeEnum.EVENT_SOURCE -> EntitySelector.EventSource
        TargetTypeEnum.SECRET -> EntitySelector.Filtered(
            EntitySelector.InZone("SECRET", side), RuleCondition.HasTag(EntitySelector.Self, "SECRET", "1")
        )
    }

    fun anchor(value: TargetSyntax): EntitySelector =
        if (value.mode == TargetModeEnum.CHOSEN) EntitySelector.Chosen("target") else selector(value)

    target.adjacentTo?.let { center ->
        source = target.positionOffsets?.let { EntitySelector.RelativePositions(anchor(center), it) }
            ?: EntitySelector.Adjacent(anchor(center), target.includeCenter)
    }
    target.keywords.forEach { source = EntitySelector.Filtered(source, keywordCondition(cardKeywordTags.getValue(it))) }
    target.statFilters.forEach { source = EntitySelector.Filtered(source, statCondition(it)) }
    if (target.condition != RuleCondition.Always) source = EntitySelector.Filtered(source, target.condition)
    if (target.other) source = EntitySelector.Except(source, target.excluded?.let(::anchor) ?: EntitySelector.Self)
    if (target.damaged) source = EntitySelector.Filtered(
        source,
        RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.Self, "DAMAGE"), IntValue.Constant(0))
    )
    if (target.excludeDormantAndUntouchable) {
        for (tag in listOf("DORMANT", "UNTOUCHABLE")) {
            source = EntitySelector.Filtered(source, RuleCondition.HasTag(EntitySelector.Self, tag, "0"))
        }
    }
    target.race?.let { source = EntitySelector.Filtered(source, RuleCondition.HasRace(EntitySelector.Self, it)) }
    if (target.noRace) source = EntitySelector.Filtered(source, RuleCondition.HasNoRace(EntitySelector.Self))
    target.excludedRace?.let {
        source = EntitySelector.Filtered(source, RuleCondition.Not(RuleCondition.HasRace(EntitySelector.Self, it)))
    }
    target.frozen?.let {
        val comparison = if (it) StatComparisonEnum.GREATER else StatComparisonEnum.EQUAL
        source = EntitySelector.Filtered(source, statCondition(StatFilterSyntax("FROZEN", comparison, 0)))
    }
    return when (target.mode) {
        TargetModeEnum.RANDOM -> EntitySelector.Random(source, target.count)
        TargetModeEnum.LEFTMOST, TargetModeEnum.RIGHTMOST -> EntitySelector.Edge(source, target.mode == TargetModeEnum.RIGHTMOST)
        else -> source
    }
}

internal fun presenceCondition(target: TargetSyntax): RuleCondition =
    RuleCondition.GreaterThan(IntValue.Count(selector(target)), IntValue.Constant(0))

internal fun friendlyBoardHasRoom(): RuleCondition = RuleCondition.LessThan(
    IntValue.Count(selector(TargetSyntax(TargetTypeEnum.MINION_OR_LOCATION, TextSideEnum.FRIENDLY))), IntValue.Constant(7)
)

internal fun handPresenceCondition(filters: List<HandCardFilterSyntax>, excludeSource: Boolean = false): RuleCondition {
    val hand = EntitySelector.InZone("HAND", SideEnum.FRIENDLY)
    val candidates = if (excludeSource) EntitySelector.Except(hand, EntitySelector.Self) else hand
    val predicates = filters.map { filter ->
        val count = IntValue.Count(handSelector(candidates, filter))
        RuleCondition.GreaterThan(count, IntValue.Constant(0))
    }
    return predicates.singleOrNull() ?: RuleCondition.All(predicates)
}

private fun handSelector(candidates: EntitySelector, filter: HandCardFilterSyntax): EntitySelector {
    val conditions = buildList {
        add(RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", filter.type))
        filter.school?.let { add(RuleCondition.HasTag(EntitySelector.Self, "SPELL_SCHOOL", it.toString())) }
        filter.race?.let { add(RuleCondition.HasRace(EntitySelector.Self, it)) }
        filter.cost?.let { add(statCondition(it)) }
    }
    return EntitySelector.Filtered(candidates, RuleCondition.All(conditions))
}

internal fun drawCondition(filter: DrawFilterSyntax): RuleCondition = when (filter) {
    DrawFilterSyntax.AnyCard -> RuleCondition.Always
    is DrawFilterSyntax.Type -> RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", filter.type.name)
    is DrawFilterSyntax.School -> RuleCondition.HasTag(EntitySelector.Self, "SPELL_SCHOOL", filter.school.toString())
    is DrawFilterSyntax.Keyword -> keywordCondition(filter.tag)
    is DrawFilterSyntax.Race -> RuleCondition.HasRace(EntitySelector.Self, filter.race)
    is DrawFilterSyntax.Stat -> statCondition(filter.filter)
    is DrawFilterSyntax.All -> RuleCondition.All(filter.filters.map(::drawCondition))
    is DrawFilterSyntax.AnyOf -> RuleCondition.Not(RuleCondition.All(filter.filters.map {
        RuleCondition.Not(
            drawCondition(it)
        )
    }))
}

internal fun statCondition(filter: StatFilterSyntax, target: EntitySelector = EntitySelector.Self): RuleCondition {
    val value = if (filter.stat == "CURRENT_HEALTH") IntValue.Add(
        IntValue.Tag(target, "HEALTH"),
        IntValue.Multiply(IntValue.Constant(-1), IntValue.Tag(target, "DAMAGE"))
    )
    else IntValue.Tag(target, filter.stat)
    val bound = IntValue.Constant(filter.value)
    return when (filter.comparison) {
        StatComparisonEnum.LESS -> RuleCondition.LessThan(value, bound)
        StatComparisonEnum.AT_MOST -> RuleCondition.Not(RuleCondition.GreaterThan(value, bound))
        StatComparisonEnum.GREATER -> RuleCondition.GreaterThan(value, bound)
        StatComparisonEnum.AT_LEAST -> RuleCondition.Not(RuleCondition.LessThan(value, bound))
        StatComparisonEnum.EQUAL -> equalValues(value, bound)
        StatComparisonEnum.EVEN -> equalValues(IntValue.Remainder(value, 2), IntValue.Constant(0))
    }
}

internal fun equalValues(left: IntValue, right: IntValue): RuleCondition =
    RuleCondition.All(
        listOf(
            RuleCondition.Not(RuleCondition.GreaterThan(left, right)),
            RuleCondition.Not(RuleCondition.LessThan(left, right))
        )
    )
