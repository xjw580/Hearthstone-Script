package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆畸变怪的弃牌与复生效果
 * @author 肖嘉威
 * @date 2026/12/2 18:10
 */
internal object TavernAberrations {
    val dukes = setOf("BG37_Giant_523", "BG37_Giant_523_G")
    private val discardScaling = setOf("BG37_049", "BG37_049_G", "BG37_Giant_528", "BG37_Giant_528_G")
    private const val discardGrowthPending = "SIM_DISCARD_GROWTH_PENDING"
    private const val initialDiscards = "SIM_TAVERN_DISCARDS_AT_IMPORT"
    private const val discardsSinceImport = "SIM_TAVERN_DISCARDS_SINCE_IMPORT"

    fun tracker(card: EntitySnapshot, snapshot: GameSnapshot): Boolean {
        if (card.zone != ZoneEnum.PLAY || card.cardType != CardTypeEnum.ENCHANTMENT) return false
        return when (card.cardId) {
            "BG36_305pe" -> snapshot.entities[card.attachedEntityId]?.cardType == CardTypeEnum.PLAYER
            "BG37_Giant_523e" -> snapshot.entities[card.attachedEntityId]?.let { it.cardId in dukes && !it.isSilenced } == true
            else -> false
        }
    }

    fun importPlayer(player: EntitySnapshot, entities: Collection<EntitySnapshot>): Map<String, String> {
        val owner = player.tags["PLAYER_ID"]?.toIntOrNull() ?: return emptyMap()
        val track =
            entities.firstOrNull { it.cardId == "BG36_MidGameEffect_000t88e" && it.zone == ZoneEnum.PLAY && it.controllerId == owner }
        val amount = track?.tags?.let { (it["TAG_SCRIPT_DATA_NUM_2"] ?: it["3"])?.toIntOrNull() }
        return buildMap {
            put(discardsSinceImport, "0")
            if (amount != null && amount >= 0) put(initialDiscards, amount.toString())
            if (amount == null && player.tags["TURN"] == "0") put(initialDiscards, "0")
            val oozeHistory =
                entities.firstOrNull { it.cardId == "BG36_305pe" && it.zone == ZoneEnum.PLAY && it.attachedEntityId == player.id }
            val discardedOozes = oozeHistory?.tags?.let { (it["TAG_SCRIPT_DATA_NUM_1"] ?: it["2"])?.toIntOrNull() }
            if (discardedOozes != null && discardedOozes >= 0) put(oozesAtImport, discardedOozes.toString())
            if (oozeHistory == null && player.tags["TURN"] == "0") put(oozesAtImport, "0")
            val held =
                entities.firstOrNull { it.cardId == ooze && it.zone == ZoneEnum.HAND && it.controllerId == owner }
            for ((index, slot) in slots.withIndex()) {
                val stat = held?.tags?.let { (it[slot] ?: it[(index + 2).toString()])?.toIntOrNull() } ?: continue
                put(oozeStats[index], stat.toString())
            }
        }
    }

    fun importedStats(card: EntitySnapshot, rule: CardRuleDefinition?): Map<String, String> {
        val form = card.cardId?.removeSuffix("_G") ?: return emptyMap()
        val fixed = when (form) {
            "BG36_113", "BG37_050", "BG37_Giant_522", "BG37_Giant_523", "BG37_Giant_526", "BG37_Giant_897" -> 1..2
            "BG37_054" -> 1..3
            "BG37_510", "BG37_515", "BG37_Giant_520" -> 1..1
            "BG37_Giant_524", "BG37_Giant_529" -> 2..2
            else -> IntRange.EMPTY
        }
        return buildMap {
            for (index in fixed) {
                val slot = "TAG_SCRIPT_DATA_NUM_$index"
                val numeric = CardScriptData.tagIds[index - 1]
                val value = card.tags[slot] ?: card.tags[numeric] ?: rule?.baseTags?.get(slot) ?: continue
                put(slot, value)
            }
            val dynamic = when (form) {
                "BG37_049", "BG37_Giant_524", "BG37_Giant_529" -> 1..1
                "BG36_305", "BG37_Giant_528", "BGFYM_005" -> 1..2
                else -> IntRange.EMPTY
            }
            for (index in dynamic) {
                val slot = "TAG_SCRIPT_DATA_NUM_$index"
                (card.tags[slot] ?: card.tags[CardScriptData.tagIds[index - 1]])?.let { put(slot, it) }
            }
            if (card.cardId in discardScaling)
                put(discardGrowthPending, if (dynamic.all { containsKey("TAG_SCRIPT_DATA_NUM_$it") }) "0" else "1")
        }
    }

    fun buffAfterDiscards(machine: ResolutionMachine, context: AbilityContext, deity: Boolean) {
        val card = machine.work.entity(context.source)
        val required = if (deity) slots else slots.take(1)
        val current = if (card.number(discardGrowthPending) == 1) {
            val display = machine.currentEffectInformation(
                "tavern:discard-growth:${card.ref}",
                "需要随从 ${card.cardId} 当前卡面显示的增益数值，攻血用逗号分隔"
            ).split(',').map { it.trim().toIntOrNull() }
            if (display.size != required.size || display.any { it == null || it < 0 })
                throw UnsupportedMechanic("弃牌成长需要 ${required.size} 个非负数值")
            val observed = display.map { requireNotNull(it) }
            for ((index, slot) in required.withIndex()) machine.work.set(card.ref, slot, observed[index])
            machine.work.set(card.ref, discardGrowthPending, 0)
            observed
        } else required.map { machine.number(card.ref, it) }
        if (deity) TavernDeity.grow(machine, context.controllerId, current[0], current[1])
        else context.event?.target?.let { ref ->
            EffectExecutor(machine).enchant(
                ref,
                EnchantmentDefinition("BG37_049e", mapOf("ATK" to current[0])),
                context.source
            )
        }
    }

    const val spellGroup = "SIM_LINKED_TAVERN_SPELLS"
    const val castsRemaining = "SIM_LINKED_TAVERN_CASTS_REMAINING"

    fun castLinkedSpell(machine: ResolutionMachine, card: SimEntity, owner: Int) {
        val group = card.tags[spellGroup] ?: return
        val remaining = machine.number(card.ref, castsRemaining)
        if (remaining <= 0) return
        val hand = orderedHand(machine, owner).filter { it.ref != card.ref && it.tags[spellGroup] == group }
        for (other in hand) machine.work.set(other.ref, castsRemaining, remaining - 1)
        if (remaining == 1 && hand.isNotEmpty())
            machine.pushProgram(
                EffectProgram(hand.map { Effect.Discard(EntitySelector.Ref(it.ref)) }),
                AbilityContext(machine.work.freeze(), card.ref, owner)
            )
    }

    private const val ooze = "BG36_305"
    private val slots = listOf("TAG_SCRIPT_DATA_NUM_1", "TAG_SCRIPT_DATA_NUM_2")
    private val oozeStats = listOf("SIM_GROWING_OOZE_ATTACK", "SIM_GROWING_OOZE_HEALTH")
    private const val oozesAtImport = "SIM_GROWING_OOZES_AT_IMPORT"
    private const val discardedInCombat = "SIM_TAVERN_COMBAT_DISCARD"

    fun generatedStats(
        machine: ResolutionMachine,
        cardId: String,
        owner: Int,
        tags: Map<String, String>
    ): Map<String, String> {
        if (cardId in discardScaling) return tags + (discardGrowthPending to "1")
        if (cardId != ooze) return tags
        val player =
            machine.work.freeze().player(owner) ?: throw RequiredInformation("player:$owner", "缺少成长软泥怪的玩家")
        val sample = machine.work.zone(owner, "HAND").firstOrNull { it.cardId == ooze }
        val known = slots.mapIndexed { i, slot -> player.number(oozeStats[i]) ?: sample?.number(slot) }
        if (known.all { it != null }) return tags + slots.zip(known.map { requireNotNull(it).toString() })
        if (player.number(oozesAtImport) == 0) return tags
        val stats = observedOozeStats(machine, owner, "需要当前获得的成长软泥怪显示的攻血增益")
        for ((index, amount) in stats.withIndex()) machine.work.set(player.ref, oozeStats[index], amount)
        return tags + slots.zip(stats.map { it.toString() })
    }

    private fun observedOozeStats(machine: ResolutionMachine, owner: Int, prompt: String): List<Int> {
        val text = machine.currentEffectInformation("tavern:ooze-stats:$owner", "$prompt，按攻击力、生命值用逗号分隔")
        val values = text.split(',').map { it.trim().toIntOrNull() }
        if (values.size != 2 || values.any { it == null || it <= 0 }) {
            throw UnsupportedMechanic("成长软泥怪的攻血增益需要两个正整数")
        }
        return values.map { requireNotNull(it) }
    }

    fun growOoze(machine: ResolutionMachine, context: AbilityContext) {
        val player =
            machine.work.freeze().player(context.controllerId) ?: throw UnsupportedMechanic("成长软泥怪缺少玩家")
        val known = context.event?.lastKnown?.entity ?: throw UnsupportedMechanic("成长软泥怪需要弃牌快照")
        val current = slots.mapIndexed { i, slot -> player.number(oozeStats[i]) ?: machine.number(known.ref, slot) }
        val next = observedOozeStats(machine, context.controllerId, "需要本次弃牌后成长软泥怪显示的新攻血增益")
        if (next.indices.any { next[it] <= current[it] })
            throw UnsupportedMechanic("成长软泥怪的新攻血增益必须高于此前的对应数值")
        val allies = machine.query(context).select(EntitySelector.Minions(SideEnum.FRIENDLY))
        val enchant = EnchantmentDefinition("BG36_305e", mapOf("ATK" to current[0], "HEALTH" to current[1]))
        val executor = EffectExecutor(machine)
        for (ally in allies) executor.enchant(ally, enchant, context.source)
        TavernDeity.grow(machine, context.controllerId, current[0], current[1])
        for ((index, slot) in slots.withIndex()) {
            machine.work.set(player.ref, oozeStats[index], next[index])
            for (card in machine.work.zone(context.controllerId, "HAND").filter { it.cardId == ooze })
                machine.work.set(card.ref, slot, next[index])
        }
    }

    fun discarded(machine: ResolutionMachine, card: SimEntity, owner: Int) {
        if (!machine.work.isTavernPlayer(owner)) return
        if (machine.work.recruit == null)
            machine.work.set(card.ref, discardedInCombat, 1)
        val player = requireNotNull(machine.work.freeze().player(owner))
        machine.work.set(player.ref, discardsSinceImport, Math.incrementExact(player.number(discardsSinceImport) ?: 0))
        val shop = machine.work.recruit?.shopkeeperId
        for (scaling in machine.work.entities.values.toList().filter {
            it.cardId in discardScaling &&
                    (it.controllerId == owner || it.controllerId == shop && it.zone == "PLAY")
        })
            machine.work.set(scaling.ref, discardGrowthPending, 1)
    }

    fun carryDiscards(machine: ResolutionMachine, combat: SimulationState, player: SimEntity, fighter: SimEntity) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val id = recruit.playerId
        val removals =
            work.zone(id, "HAND").filter { combat.tavernCombatEntity(id, it.ref)?.number(discardedInCombat) == 1 }
        for (card in removals) {
            work.set(card.ref, "ZONE", "GRAVEYARD")
            work.set(card.ref, "ZONE_POSITION", 0)
        }
        if (removals.isNotEmpty()) {
            work.compact(id, "HAND")
            recruit.pool?.let { work.recruit = recruit.copy(pool = it.release(removals.map { card -> card.ref })) }
        }
        for (tag in oozeStats) fighter.number(tag)?.let { work.set(player.ref, tag, it) }
        fighter.number(discardsSinceImport)?.let { work.set(player.ref, discardsSinceImport, it) }
        for (card in work.entities.values.toList().filter { it.controllerId == id && it.cardId in discardScaling }) {
            val battle = combat.tavernCombatEntity(id, card.ref) ?: continue
            for (tag in slots + discardGrowthPending) battle.number(tag)?.let { work.set(card.ref, tag, it) }
        }
        for (card in work.zone(id, "HAND").filter { it.cardId == ooze })
            for ((index, slot) in slots.withIndex()) fighter.number(oozeStats[index])
                ?.let { work.set(card.ref, slot, it) }
    }

    private fun orderedHand(machine: ResolutionMachine, owner: Int): List<SimEntity> =
        machine.work.zone(owner, "HAND").sortedBy { machine.number(it.ref, "ZONE_POSITION") }

    fun discardNeighbors(machine: ResolutionMachine, context: AbilityContext, effect: Effect.DiscardHandNeighbors) {
        val selected = machine.query(context).select(effect.center).singleOrNull() ?: return
        val hand = orderedHand(machine, context.controllerId)
        val index = hand.indexOfFirst { it.ref == selected }
        if (index < 0) return
        val neighbors = hand.subList(maxOf(0, index - 1), minOf(hand.size, index + 2))
        discard(machine, context, neighbors, Effect.GainGold(effect.goldPerCard))
    }

    fun discardHand(machine: ResolutionMachine, context: AbilityContext, effect: Effect.DiscardHandForStats) {
        val buff = Effect.ModifyStats(EntitySelector.Minions(SideEnum.FRIENDLY), effect.attack, effect.health)
        discard(machine, context, orderedHand(machine, context.controllerId), buff)
    }

    private fun discard(machine: ResolutionMachine, context: AbilityContext, cards: List<SimEntity>, reward: Effect) {
        val payments = cards.map { card ->
            val ref = EntitySelector.Ref(card.ref)
            val inHand = RuleCondition.HasTag(ref, "ZONE", "HAND")
            Effect.Conditional(inHand, EffectProgram(listOf(Effect.Discard(ref), reward)))
        }
        machine.pushProgram(EffectProgram(payments), context)
    }

    fun reborn(machine: ResolutionMachine, context: AbilityContext, effect: Effect.RebornLeftmostAberrations) {
        val selector = EntitySelector.Filtered(
            EntitySelector.Minions(SideEnum.FRIENDLY),
            RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.ABERRATION)
        )
        val targets =
            machine.query(context).select(selector).sortedBy { machine.number(it, "ZONE_POSITION") }.take(effect.count)
        val executor = EffectExecutor(machine)
        val id = if (effect.duration == EffectDurationEnum.UNTIL_NEXT_RECRUIT) "BG37_512e2" else "BG37_512e"
        for (ref in targets) executor.enchant(
            ref,
            EnchantmentDefinition(id, mapOf("REBORN" to 1), duration = effect.duration),
            context.source
        )
    }

    fun inheritDiscard(machine: ResolutionMachine, context: AbilityContext, multiplier: Int) {
        val card = context.event?.lastKnown?.entity ?: throw UnsupportedMechanic("获取被弃随从的属性需要弃牌快照")
        val query = machine.query(context)
        val stats = buildMap {
            val attack = query.value(IntValue.LastKnownTargetTag("ATK"))
            val health = Math.subtractExact(query.value(IntValue.LastKnownTargetTag("HEALTH")), query.value(IntValue.LastKnownTargetTag("DAMAGE")))
            put("ATK", Math.multiplyExact(attack, multiplier))
            put("HEALTH", Math.multiplyExact(health, multiplier))
            for (tag in ResolutionQuery.bonusKeywordTags) if ((card.number(tag) ?: 0) > 0) put(tag, 1)
        }
        EffectExecutor(machine).enchant(
            context.source,
            EnchantmentDefinition("discarded-minion", stats),
            context.source
        )
    }
}
