package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.*

internal fun AbilityContext.forEffect(
    state: SimulationState = this.state,
    source: SimEntityRef = this.source,
    selections: Map<String, List<SimEntityRef>> = this.selections,
    lastKnown: LastKnownEntity? = this.lastKnown,
    spentMana: Int? = this.spentMana,
) = AbilityContext(state, source, controllerId, selections, event, lastKnown, abilityInstanceId, automaticBattlecry, spentMana)

/**
 * 目标与数值声明的统一解释器；不会通过试运行卡牌效果推测目标。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class ResolutionQuery(
    private val state: SimulationState,
    private val context: AbilityContext,
    private val information: Map<String, String>,
    private val strictMembership: Boolean = false,
    private val operation: Long = 0,
    private val pendingDestruction: Set<SimEntityRef> = emptySet(),
    private val pendingCostOf: SimEntityRef? = null,
    private val chooseRandom: (List<SimEntityRef>, Int, Boolean) -> List<SimEntityRef>,
) {
    fun select(selector: EntitySelector): List<SimEntityRef> = when (selector) {
        EntitySelector.Self -> listOf(context.source)
        EntitySelector.Controller -> listOf(state.player(context.controllerId)?.ref
            ?: throw RequiredInformation("player:${context.controllerId}", "缺少能力控制者的玩家实体"))
        is EntitySelector.Ref -> listOf(selector.ref).filter(state.entities::containsKey)
        is EntitySelector.Chosen -> context.selections[selector.key]
            ?: throw IllegalArgumentException("能力未声明或动作未提供目标：${selector.key}")
        is EntitySelector.Hero -> inPlay(selector.side, setOf("HERO")).map { it.ref }
        is EntitySelector.Minions -> activeCharacters(selector.side, setOf("MINION"))
        EntitySelector.TavernMinions -> {
            val recruit = state.recruit ?: throw UnsupportedMechanic("酒馆随从目标需要招募阶段")
            inPlay(SideEnum.FRIENDLY, setOf("MINION"), recruit.shopkeeperId).map { it.ref }
        }
        EntitySelector.TavernMinionsWithGoldenForm -> select(EntitySelector.Minions(SideEnum.ANY)).filter { ref ->
            val minion = requireNotNull(state.entity(ref))
            (minion.controllerId == context.controllerId || minion.controllerId == state.recruit?.shopkeeperId) &&
                minion.number("PREMIUM") != 1 && (minion.number("BACON_TRIPLE_UPGRADE_MINION_ID") ?: minion.number("1429") ?: 0) > 0
        }
        EntitySelector.TavernStatSpellsInHand -> state.recruit?.takeIf { it.playerId == context.controllerId }?.let { recruit ->
            select(EntitySelector.InZone("HAND")).mapNotNull(state::entity).filter { card ->
                card.tags["CARDTYPE"] in setOf("SPELL", "BATTLEGROUND_SPELL") &&
                    (recruit.pool?.cards?.get(card.cardId)?.grantsMinionStats ?: (card.number("4254") == 1))
            }.map { it.ref }
        }.orEmpty()
        EntitySelector.TavernStatSpellBuyButtons -> state.recruit?.takeIf { it.playerId == context.controllerId }?.let { recruit ->
            TavernShop.goods(state, recruit).filter { card ->
                card.tags["CARDTYPE"] == "BATTLEGROUND_SPELL" &&
                    (recruit.pool?.cards?.get(card.cardId)?.grantsMinionStats ?: (card.number("4254") == 1))
            }.mapNotNull { recruit.buyButtons[recruit.actionId(it.ref)]?.let(recruit::reference) }
        }.orEmpty()
        EntitySelector.TavernSpellBuyButtons -> state.recruit?.takeIf { it.playerId == context.controllerId }?.let { recruit ->
            TavernShop.goods(state, recruit).filter { it.tags["CARDTYPE"] == "BATTLEGROUND_SPELL" }
                .mapNotNull { recruit.buyButtons[recruit.actionId(it.ref)]?.let(recruit::reference) }
        }.orEmpty()
        EntitySelector.TavernBattlecryBuyButtons -> state.recruit?.takeIf { it.playerId == context.controllerId }?.let { recruit ->
            TavernShop.goods(state, recruit).filter { card ->
                card.tags["CARDTYPE"] == "MINION" && card.number("SILENCED") != 1 &&
                    (card.abilities.any { it.enabled && it.definition.kind == AbilityKindEnum.BATTLECRY } || number(card.ref, "BATTLECRY") > 0)
            }.mapNotNull { recruit.buyButtons[recruit.actionId(it.ref)]?.let(recruit::reference) }
        }.orEmpty()
        is EntitySelector.Characters -> activeCharacters(selector.side, setOf("HERO", "MINION"))
        is EntitySelector.Edge -> {
            val refs = select(selector.candidates)
            val zones = refs.map { text(it, "ZONE") to number(it, "CONTROLLER") }.distinct()
            val positions = refs.map { it to number(it, "ZONE_POSITION") }
            if (zones.size > 1 || positions.any { it.second <= 0 } || positions.distinctBy { it.second }.size != positions.size)
                throw UnsupportedMechanic("最左或最右目标需要同一方同一区域中明确且唯一的站位")
            val target = if (selector.rightmost) positions.maxByOrNull { it.second } else positions.minByOrNull { it.second }
            listOfNotNull(target?.first)
        }
        is EntitySelector.Adjacent -> relativeMinions(selector.center, -1..1, selector.includeCenter)
        is EntitySelector.RelativePositions -> relativeMinions(selector.center, selector.offsets, true)
        is EntitySelector.InZone -> state.entities.values.filter { entity ->
            val type = information[attributeKey(entity.ref, "CARDTYPE")] ?: entity.tags["CARDTYPE"]
            val zone = information[attributeKey(entity.ref, "ZONE")] ?: entity.zone
            val controller = information[attributeKey(entity.ref, "CONTROLLER")]?.toInt() ?: entity.controllerId
            val knownSideMatches = controller == null || when (selector.side) {
                SideEnum.ANY -> true
                SideEnum.FRIENDLY -> controller == context.controllerId
                SideEnum.ENEMY -> controller != context.controllerId
            }
            type !in setOf("GAME", "PLAYER") && (zone == null || zone == selector.zone) && knownSideMatches &&
                text(entity.ref, "ZONE") == selector.zone && when (selector.side) {
                    SideEnum.ANY -> true
                    SideEnum.FRIENDLY -> number(entity.ref, "CONTROLLER") == context.controllerId
                    SideEnum.ENEMY -> number(entity.ref, "CONTROLLER") != context.controllerId
                }
        }.map { it.ref }
        is EntitySelector.Except -> select(selector.candidates) - select(selector.excluded).toSet()
        is EntitySelector.Conditional -> if (matches(selector.condition)) select(selector.candidates) else emptyList()
        is EntitySelector.Filtered -> select(selector.candidates).filter { ref ->
            ResolutionQuery(state, context.forEffect(state, source = ref), information, strictMembership,
                operation, pendingDestruction, pendingCostOf, chooseRandom).matches(selector.condition)
        }
        is EntitySelector.Random -> chooseRandom(select(selector.candidates), selector.count, selector.distinct)
        is EntitySelector.HighestHealth -> {
            val health = select(selector.candidates).associateWith { number(it, "HEALTH") - number(it, "DAMAGE") }
            val highest = health.values.maxOrNull()
            chooseRandom(health.filterValues { it == highest }.keys.toList(), 1, true)
        }
        EntitySelector.EventTarget -> listOfNotNull(context.event?.target)
        EntitySelector.SpellTarget -> listOfNotNull(context.event?.spellTarget)
        EntitySelector.EventSource -> listOfNotNull(context.event?.source)
    }

    private fun relativeMinions(centerSelector: EntitySelector, offsets: IntRange, includeCenter: Boolean): List<SimEntityRef> =
        select(centerSelector).flatMap { centerRef ->
            val center = state.entity(centerRef)
            val centerZone = if (strictMembership) information[attributeKey(centerRef, "ZONE")] ?: center?.zone else center?.zone
            val centerType = if (strictMembership) information[attributeKey(centerRef, "CARDTYPE")] ?: center?.tags?.get("CARDTYPE") else center?.tags?.get("CARDTYPE")
            if (strictMembership && center != null && (centerZone == null || centerZone == "PLAY") &&
                (centerType == null || centerType in setOf("MINION", "LOCATION"))) {
                if (centerZone == null) text(centerRef, "ZONE")
                if (centerType == null) text(centerRef, "CARDTYPE")
            }
            if (centerZone != "PLAY") {
                if (context.lastKnown?.entity?.let { it.ref == centerRef && it.zone == "PLAY" } == true)
                    throw UnsupportedMechanic("离场实体的相邻关系需要完整历史战场位置：$centerRef")
                emptyList()
            } else if (centerType !in setOf("MINION", "LOCATION")) {
                emptyList()
            } else {
                val controller = number(centerRef, "CONTROLLER")
                val board = (if (strictMembership) inPlay(SideEnum.FRIENDLY, setOf("MINION", "LOCATION"), controller)
                else state.entities.values.filter {
                    it.zone == "PLAY" && (it.ref == centerRef || it.controllerId == controller) &&
                        it.tags["CARDTYPE"] in setOf("MINION", "LOCATION")
                }).map { it to number(it.ref, "ZONE_POSITION") }
                if (board.any { it.second <= 0 } || board.map { it.second }.distinct().size != board.size)
                    throw UnsupportedMechanic("相邻目标需要唯一且为正数的战场位置")
                val ordered = board.sortedBy { it.second }.map { it.first }
                val index = ordered.indexOfFirst { it.ref == centerRef }
                ordered.filterIndexed { position, _ -> position - index in offsets && (includeCenter || position != index) }
                    .filter { (if (strictMembership) text(it.ref, "CARDTYPE") else it.tags["CARDTYPE"]) == "MINION" }.map { it.ref }
            }
        }.distinct()

    fun value(expression: IntValue): Int = when (expression) {
        IntValue.OtherAutomatonsSummoned -> {
            val owner = state.recruit?.playerId ?: context.controllerId
            val player = state.player(owner) ?: throw RequiredInformation("player:$owner", "缺少星元自动机所属玩家")
            val total = number(player.ref, TavernMechs.automatonCount)
            if (total < 0) throw UnsupportedMechanic("星元自动机召唤总数不能为负数")
            val source = state.entity(context.source)
            if (source?.zone == "PLAY" && source.controllerId == owner) (total - 1).coerceAtLeast(0) else total
        }
        IntValue.ManaAfterActionCost -> {
            if (state.recruit != null) throw UnsupportedMechanic("读取剩余法力值需要构筑对局")
            val player = state.player(context.controllerId) ?: throw RequiredInformation("player:${context.controllerId}", "缺少能力控制者")
            val remaining = player.availableMana() - (pendingCostOf?.let { number(it, "COST") } ?: 0)
            remaining.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        }
        IntValue.SpentMana -> context.spentMana ?: throw UnsupportedMechanic("读取实付法力值需要消耗全部法力值的效果")
        IntValue.EventAmount -> context.event?.amount ?: throw UnsupportedMechanic("当前事件没有可供规则读取的数值")
        is IntValue.LastKnownTargetTag -> {
            val event = context.event ?: throw UnsupportedMechanic("读取目标的事件快照需要触发事件")
            val entity = event.lastKnown?.entity?.takeIf { it.ref == event.target }
                ?: throw UnsupportedMechanic("当前事件没有保留目标的状态")
            val key = "event-tag:${event.order}:${entity.ref}:${expression.name}"
            entity.number(expression.name) ?: information[key]?.let { input ->
                val number = input.toIntOrNull() ?: throw UnsupportedMechanic("事件目标的标签必须为整数：${expression.name}")
                if (expression.name == "ATK") number.coerceAtLeast(0) else number
            } ?: throw RequiredInformation(key, "需要事件发生时目标 ${entity.ref} 的 ${expression.name}")
        }
        IntValue.AvailableTavernGold -> {
            if (state.recruit?.playerId != context.controllerId) throw UnsupportedMechanic("读取铸币需要当前招募玩家")
            val player = state.player(context.controllerId) ?: throw RequiredInformation("player:${context.controllerId}", "缺少招募玩家")
            TavernShop.gold(player).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }
        IntValue.CurrentTavernTier -> {
            if (state.recruit?.playerId != context.controllerId && state.entities.values.none {
                    it.tags["CARDTYPE"] == "GAME" && it.number("BACON_IN_COMBAT_PHASE") == 1
                }) throw UnsupportedMechanic("读取酒馆等级需要当前招募玩家或酒馆战斗中的玩家")
            val player = state.player(context.controllerId) ?: throw RequiredInformation(
                "player:${context.controllerId}",
                "缺少酒馆玩家"
            )
            number(
                player.ref,
                "PLAYER_TECH_LEVEL"
            ).also { if (it < 1) throw UnsupportedMechanic("玩家的酒馆等级必须为正数") }
        }
        IntValue.DeathrattleSummonPosition -> {
            val event = context.event
            if (event?.kind == EventKindEnum.DIED && event.target == context.source) {
                val key = "death-position:${event.order}:${context.source}"
                val position = event.lastKnown?.positionAtDeath ?: information[key]?.let {
                    it.toIntOrNull()?.takeIf { value -> value in 1..7 }
                        ?: throw UnsupportedMechanic("随从离场位置必须在 1 至 7 之间")
                } ?: throw RequiredInformation(key, "需要该随从在同批死亡中被移除时的战场位置，从 1 开始")
                (position - 1).coerceAtMost(inPlay(SideEnum.FRIENDLY, setOf("MINION", "LOCATION")).size)
            } else {
                if (text(context.source, "ZONE") != "PLAY") throw UnsupportedMechanic("主动触发亡语召唤需要来源仍在场上")
                number(context.source, "ZONE_POSITION")
            }
        }
        IntValue.WarbandBonusKeywordCount -> {
            if (state.recruit?.playerId != context.controllerId &&
                state.entities.values.none { it.tags["CARDTYPE"] == "GAME" && it.tags["BACON_IN_COMBAT_PHASE"] == "1" })
                throw UnsupportedMechanic("战队额外关键词计数需要酒馆对战")
            val warband = inPlay(SideEnum.FRIENDLY, setOf("MINION")).filter {
                (it.number("DORMANT") ?: 0) == 0 && (it.number("UNTOUCHABLE") ?: 0) == 0
            }
            bonusKeywordTags.count { tag -> warband.any { number(it.ref, tag) > 0 } }
        }
        is IntValue.Constant -> expression.value
        is IntValue.Memory -> {
            val id = requireNotNull(context.abilityInstanceId) { "能力记忆只能在能力实例中读取" }
            val instance = state.entities.values.asSequence().flatMap { it.abilities.asSequence() }.singleOrNull { it.id == id }
                ?: context.lastKnown?.entity?.abilities?.singleOrNull { it.id == id }
            require(instance != null && expression.key in instance.definition.memoryDefaults) { "能力未声明记忆键：${expression.key}" }
            instance.memory[expression.key] ?: information["memory:$id:${expression.key}"]?.toInt()
                ?: throw RequiredInformation("memory:$id:${expression.key}", "能力历史计数未知：${expression.key}")
        }
        is IntValue.Tag -> {
            val target = expression.target
            val selected = select(target)
            if (selected.isEmpty() && target is EntitySelector.Hero && target.side != SideEnum.ANY) {
                val key = "hero-attribute:${player(target.side)}:${expression.name}"
                information[key]?.toInt() ?: throw RequiredInformation(key, "缺少对应英雄的 ${expression.name}")
            } else {
                val bound = if (target == EntitySelector.Self && context.abilityInstanceId != null &&
                    expression.name.startsWith("TAG_SCRIPT_DATA_NUM_")) {
                    val ability = state.entity(context.source)?.abilities?.find { it.id == context.abilityInstanceId }
                        ?: context.lastKnown?.entity?.abilities?.find { it.id == context.abilityInstanceId }
                    ability?.sourceScriptData?.get(expression.name)
                } else null
                bound ?: number(selected.single(), expression.name)
            }
        }
        is IntValue.Count -> select(expression.targets).size
        is IntValue.Add -> Math.addExact(value(expression.left), value(expression.right))
        is IntValue.Multiply -> Math.multiplyExact(value(expression.left), value(expression.right))
        is IntValue.Remainder -> Math.floorMod(value(expression.value), expression.divisor)
    }

    fun matches(condition: RuleCondition): Boolean = when (condition) {
        RuleCondition.Always -> true
        is RuleCondition.ExcessSummonHasRace -> context.event?.takeIf { it.kind == EventKindEnum.EXCESS_SUMMON }?.let { event ->
            val key = "excess-summon-races:${event.order}"
            val races = event.excessSummonRaces ?: information[key]?.let { answer ->
                if (answer.isBlank()) emptySet() else answer.split(',').map { CardRaceEnum.valueOf(it.trim()) }.toSet()
            } ?: throw RequiredInformation(key, "需要未能入场的随从种族，以逗号分隔；无种族时留空")
            includesRace(races, condition.race)
        } == true
        RuleCondition.NoMinionsInDeck -> noMinionsInDeck()
        RuleCondition.SourceIsEventTarget -> context.event?.target == context.source
        RuleCondition.ControllerIsEventSource -> context.event?.source?.let { it == state.player(context.controllerId)?.ref } == true
        RuleCondition.EventTargetIsFriendly -> context.event?.let { event ->
            val controller = event.lastKnown?.takeIf { it.entity.ref == event.target }?.controllerId
                ?: event.target?.let(state::entity)?.controllerId
            controller == context.controllerId
        } == true
        RuleCondition.FriendlyDeathrattleMinionDied -> context.event?.lastKnown?.let { last ->
            last.controllerId == context.controllerId && last.entity.tags["CARDTYPE"] == "MINION" &&
                (last.entity.tags["DEATHRATTLE"] == "1" || last.entity.abilities.any {
                    it.enabled && it.definition.kind == AbilityKindEnum.DEATHRATTLE
                })
        } == true
        is RuleCondition.FriendlyCardPlayedAtMostTier -> context.event?.let { event ->
            val played = event.lastKnown?.entity ?: event.source?.let(state::entity)
            val tier = played?.number("TECH_LEVEL") ?: played?.number("1440")
            played?.controllerId == context.controllerId && played.ref != context.source && tier != null && tier in 1..value(condition.tier)
        } == true
        RuleCondition.AnotherFriendlyMinionPlayed -> context.event?.let { event ->
            val played = event.lastKnown?.entity ?: event.source?.let(state::entity)
            played?.tags?.get("CARDTYPE") == "MINION" && played.controllerId == context.controllerId && played.ref != context.source
        } == true
        RuleCondition.FriendlySpellCastOnSelf -> context.event?.let { event ->
            event.spellTarget == context.source && event.source?.let(state::entity)?.let { spell ->
                spell.controllerId == context.controllerId && spell.tags["CARDTYPE"] in setOf("SPELL", "BATTLEGROUND_SPELL")
            } == true
        } == true
        RuleCondition.EventTargetSurvivedDamage -> context.event?.let { event ->
            event.kind == EventKindEnum.DAMAGED && event.lastKnown?.markedForDestruction != true &&
                value(IntValue.LastKnownTargetTag("HEALTH")) > value(IntValue.LastKnownTargetTag("DAMAGE"))
        } == true
        RuleCondition.Rally, RuleCondition.SourceIsEventSource -> context.event?.source == context.source
        is RuleCondition.InPlay -> select(condition.target).any { ref ->
            state.entity(ref)?.zone == "PLAY" && (!condition.requireAlive ||
                    ref !in pendingDestruction && number(ref, "HEALTH") > number(ref, "DAMAGE"))
        }
        is RuleCondition.CardIs -> select(condition.target).any {
            val id = (state.entity(it) ?: context.lastKnown?.entity?.takeIf { last -> last.ref == it })?.cardId
                ?: throw RequiredInformation("card:$it", "选择目标需要卡牌身份")
            id == condition.cardId
        }
        RuleCondition.EventIsTavernSpell -> context.event?.tavernSpell == true
        RuleCondition.InFriendlyRecruit -> state.recruit?.playerId == context.controllerId
        is RuleCondition.HasTag -> select(condition.target).any { text(it, condition.tag) == condition.value }
        is RuleCondition.HasRace -> select(condition.target).any { hasRace(it, condition.race) }
        is RuleCondition.HasNoRace -> select(condition.target).any { ref ->
            if (text(ref, "CARDTYPE") != "MINION") false else {
                val entity = state.entity(ref) ?: context.lastKnown!!.entity
                val races = information[racesKey(ref)]?.let { input ->
                    if (input.isEmpty()) emptySet() else input.split(',').map(CardRaceEnum::valueOf).toSet()
                } ?: entity.races
                val primary = CardRaceEnum.fromTag(information[attributeKey(ref, "CARDRACE")] ?: entity.tags["CARDRACE"])
                if (races != null && primary !in nonRaces && !includesRace(races, primary))
                    throw RequiredInformation(racesKey(ref), "实体 $ref 的完整种族与主种族 $primary 冲突")
                if (races == null && primary in nonRaces)
                    throw RequiredInformation(racesKey(ref), "实体 $ref 的完整种族未知；无种族时提供空字符串")
                if (primary !in nonRaces) false else races!!.all { it in nonRaces }
            }
        }
        is RuleCondition.GreaterThan -> value(condition.left) > value(condition.right)
        is RuleCondition.LessThan -> value(condition.left) < value(condition.right)
        is RuleCondition.Not -> !matches(condition.condition)
        is RuleCondition.ArmorChangedThisTurn -> {
            val owner = state.player(context.controllerId) ?: throw RequiredInformation("player:${context.controllerId}", "缺少玩家实体")
            val history = owner.turnState
            val known = if (condition.gainsOnly) history.heroGainedArmor ?: history.heroArmorChanged?.takeIf { !it }
                else history.heroArmorChanged ?: history.heroGainedArmor?.takeIf { it }
            known ?: throw RequiredInformation(armorHistoryKey(owner.ref, condition.gainsOnly),
                if (condition.gainsOnly) "需要确认本回合该玩家的英雄是否获得过护甲" else "需要确认本回合该玩家的英雄护甲是否改变过")
        }
        is RuleCondition.ControllerTurn -> {
            val currentPlayer = state.currentPlayerId
                ?: throw RequiredInformation("currentPlayerId", "当前回合玩家未知")
            (currentPlayer == context.controllerId) == condition.ownTurn
        }
        is RuleCondition.All -> condition.conditions.all(::matches)
    }

    private fun noMinionsInDeck(): Boolean {
        val owner = context.controllerId
        val deck = state.entities.values.filter { it.zone == "DECK" && it.controllerId == owner }
        val total = state.player(owner)?.number("NUM_CARDS_IN_DECK")
        if (total != null && total < deck.size) throw UnsupportedMechanic("己方观测牌库实体数超过剩余牌数")
        val types = deck.map { CardTypeEnum.fromTag(it.tags["CARDTYPE"]) }
        if (CardTypeEnum.MINION in types) return false
        if (total == deck.size && types.none { it in unknownCardTypes }) return true
        val key = "no-minions-in-deck:$operation:$owner"
        val answer = information[key] ?: throw RequiredInformation(key, "请确认己方当前牌库是否没有随从牌：true 或 false")
        return answer.toBooleanStrictOrNull() ?: throw UnsupportedMechanic("牌库是否没有随从牌必须为 true 或 false")
    }

    fun player(side: SideEnum): Int = when (side) {
        SideEnum.FRIENDLY -> context.controllerId
        SideEnum.ENEMY -> state.entities.values.mapNotNull { it.tags["PLAYER_ID"]?.toInt() }.distinct()
            .single { it != context.controllerId }
        SideEnum.ANY -> throw IllegalArgumentException("该效果必须指定单方玩家")
    }

    fun number(ref: SimEntityRef, tag: String): Int = text(ref, tag).toInt()

    fun text(ref: SimEntityRef, tag: String): String {
        val entity = state.entity(ref) ?: context.lastKnown?.entity?.takeIf { it.ref == ref }
            ?: throw IllegalArgumentException("模拟实体不存在：$ref")
        val overload = if (tag == "HAS_OVERLOAD") entity.number("OVERLOAD") else null
        val value = information[attributeKey(ref, tag)] ?: when {
            tag == "BACON_RALLY" && entity.tags["CARDTYPE"] == "MINION" -> when {
                entity.number("SILENCED") == 1 -> "0"
                entity.abilities.any { it.enabled && it.definition.trigger?.condition == RuleCondition.Rally } -> "1"
                else -> entity.tags[tag] ?: entity.tags["4204"] ?: "0"
            }
            tag == "BACON_TIMEWARPED" && entity.tags["CARDTYPE"] == "MINION" ->
                entity.tags[tag] ?: entity.tags["4503"] ?: entity.cardId?.let { "0" }
            tag == AuraResolver.HERO_POWER_DAMAGE_BONUS && entity.tags["CARDTYPE"] == "PLAYER" ->
                AuraResolver.heroPowerDamageBonus(entity, state.auraContributions).toString()
            tag == "HAS_OVERLOAD" && entity.tags["SILENCED"] == "1" -> "0"
            overload != null -> if (overload > 0) "1" else "0"
            else -> entity.tags[tag]
        }
            ?: throw RequiredInformation(attributeKey(ref, tag), "缺少实体 $ref 的 $tag")
        return when {
            tag == "ATK" -> value.toInt().coerceAtLeast(0).toString()
            tag == "COST" && entity.turnState.echoCopy && entity.zone == "HAND" -> value.toInt().coerceAtLeast(1).toString()
            tag == "COST" && entity.zone == "HAND" -> value.toInt().coerceAtLeast(0).toString()
            tag == "COST" && state.recruit?.let { it.actionId(ref) in it.buyButtons.values } == true ->
                value.toInt().coerceAtLeast(0).toString()
            else -> value
        }
    }

    fun mostCommonTavernRaces(): Set<CardRaceEnum> {
        val counts = select(EntitySelector.Minions(SideEnum.FRIENDLY)).flatMap(::tavernMinionRaces)
            .filter { it != CardRaceEnum.ALL }.groupingBy { it }.eachCount()
        val highest = counts.values.maxOrNull()
        return counts.filterValues { it == highest }.keys
    }

    fun tavernMinionRaces(ref: SimEntityRef): Set<CardRaceEnum> {
        val entity = state.entities.getValue(ref)
        val primary = CardRaceEnum.fromTag(information[attributeKey(ref, "CARDRACE")] ?: entity.tags["CARDRACE"])
        val races = information[racesKey(ref)]?.let { value ->
            if (value.isEmpty()) emptySet() else value.split(',').map(CardRaceEnum::valueOf).toSet()
        } ?: entity.races ?: if (primary == CardRaceEnum.ALL) setOf(primary) else
            throw RequiredInformation(racesKey(ref), "需要所选随从完整的当前种族，以逗号分隔；无种族时提供空字符串")
        if (primary !in nonRaces && primary !in races && CardRaceEnum.ALL !in races)
            throw RequiredInformation(racesKey(ref), "所选随从的完整种族与主种族冲突")
        return races - nonRaces
    }

    private fun hasRace(ref: SimEntityRef, race: CardRaceEnum): Boolean {
        if (race in nonRaces || text(ref, "CARDTYPE") != "MINION") return false
        val entity = state.entity(ref) ?: context.lastKnown!!.entity
        val races = information[racesKey(ref)]?.let { value ->
            if (value.isEmpty()) emptySet() else value.split(',').map(CardRaceEnum::valueOf).toSet()
        } ?: entity.races
        val primary = CardRaceEnum.fromTag(information[attributeKey(ref, "CARDRACE")] ?: entity.tags["CARDRACE"])
        if (races != null) {
            if (primary !in nonRaces && !includesRace(races, primary))
                throw RequiredInformation(racesKey(ref), "实体 $ref 的完整种族与主种族 $primary 冲突；请提供与主种族一致的完整种族，以逗号分隔")
            return includesRace(races, race)
        }
        if (primary == race || primary == CardRaceEnum.ALL && race in minionTribes) return true
        throw RequiredInformation(racesKey(ref), "实体 $ref 的完整种族未知；请提供以逗号分隔的种族名称，无种族时提供空字符串")
    }

    private fun activeCharacters(side: SideEnum, types: Set<String>): List<SimEntityRef> =
        inPlay(side, types).filter { state.recruit != null || (it.number("DORMANT") ?: 0) == 0 }.map { it.ref }

    private fun inPlay(side: SideEnum, types: Set<String>, controller: Int = context.controllerId): List<SimEntity> {
        if (!strictMembership) return entities(side, controller).filter { it.zone == "PLAY" && it.tags["CARDTYPE"] in types }
        return state.entities.values.filter { entity ->
            val type = information[attributeKey(entity.ref, "CARDTYPE")] ?: entity.tags["CARDTYPE"]
            val zone = information[attributeKey(entity.ref, "ZONE")] ?: entity.zone
            val owner = information[attributeKey(entity.ref, "CONTROLLER")]?.toInt() ?: entity.controllerId
            fun matchesSide(value: Int) = when (side) {
                SideEnum.ANY -> true
                SideEnum.FRIENDLY -> value == controller
                SideEnum.ENEMY -> value != controller
            }
            (type == null || type in types) && (zone == null || zone == "PLAY") &&
                (owner == null || matchesSide(owner)) && text(entity.ref, "CARDTYPE") in types &&
                text(entity.ref, "ZONE") == "PLAY" && (side == SideEnum.ANY || matchesSide(number(entity.ref, "CONTROLLER")))
        }
    }

    private fun entities(side: SideEnum, controller: Int = context.controllerId): List<SimEntity> = state.entities.values.filter {
        when (side) {
            SideEnum.ANY -> true
            SideEnum.FRIENDLY -> it.controllerId == controller
            SideEnum.ENEMY -> it.controllerId != null && it.controllerId != controller
        }
    }

    companion object {
        private val unknownCardTypes = setOf(CardTypeEnum.BLANK, CardTypeEnum.INVALID, CardTypeEnum.UNKNOWN)
        val bonusKeywordTagIds = mapOf("TAUNT" to "190", "DIVINE_SHIELD" to "194", "REBORN" to "1085",
            "KEYWORD_RESILIENT" to "4983", "WINDFURY" to "189", "VENOMOUS" to "2853")
        val bonusKeywordTags = bonusKeywordTagIds.keys
        private val nonRaces = setOf(CardRaceEnum.INVALID, CardRaceEnum.BLANK, CardRaceEnum.UNKNOWN)
        private val minionTribes = setOf(CardRaceEnum.BEAST, CardRaceEnum.DEMON, CardRaceEnum.DRAGON, CardRaceEnum.ELEMENTAL,
            CardRaceEnum.MECHANICAL, CardRaceEnum.MURLOC, CardRaceEnum.PIRATE, CardRaceEnum.TOTEM, CardRaceEnum.UNDEAD,
            CardRaceEnum.NAGA, CardRaceEnum.QUILBOAR, CardRaceEnum.DRAENEI, CardRaceEnum.ABERRATION)
        fun includesRace(races: Set<CardRaceEnum>, race: CardRaceEnum) =
            race in races || CardRaceEnum.ALL in races && race in minionTribes
        fun attributeKey(ref: SimEntityRef, tag: String) = "entity:$ref:$tag"
        fun racesKey(ref: SimEntityRef) = "races:$ref"
        fun armorHistoryKey(ref: SimEntityRef, gainsOnly: Boolean) = "armor-history:${if (gainsOnly) "gain" else "change"}:$ref"
    }
}

internal class RequiredInformation(val key: String, val description: String) : RuntimeException(description)
internal class UnsupportedMechanic(val feature: String) : RuntimeException(feature)
