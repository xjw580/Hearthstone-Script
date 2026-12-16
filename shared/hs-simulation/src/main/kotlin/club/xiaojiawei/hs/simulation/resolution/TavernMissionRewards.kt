package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆随从完成使命时的一次性奖励。
 * @author 肖嘉威
 * @date 2026/12/2 17:22
 */
internal fun rewardTavernMission(machine: ResolutionMachine, context: AbilityContext, card: SimEntity) {
    val cardId = requireNotNull(card.cardId)
    val copies = if (cardId.endsWith("_G")) 2 else 1
    val owner = context.controllerId
    val self = EntitySelector.Self
    fun slot(index: Int) = IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_$index")

    val rewards = when (cardId.removeSuffix("_G")) {
        "BG35_814" -> listOf(
            Effect.Enchant(
                self, EnchantmentDefinition(
                    "BG35_814e", mapOf("DIVINE_SHIELD" to 1),
                    duration = EffectDurationEnum.THROUGH_TAVERN_COMBAT
                )
            )
        )

        "BG30_103" -> {
            repeat(minOf(copies, missionHandSpace(machine, owner))) {
                TavernTriples.grantReward(machine, context.source, owner)
            }
            return
        }

        "BG36_763" -> listOf(Effect.AddToHand("BG28_830", copies))
        "BG37_001" -> List(copies) { Effect.DiscoverTavernMinion(IntValue.Constant(4)) }
        "BG37_008" -> List(copies) { Effect.GainGoldenTavernDemon }

        "BG37_037" -> listOf(Effect.IncreaseBloodGems(slot(3), slot(4)))
        "BG37_042" -> listOf(Effect.IncreaseTavernTribeStats(CardRaceEnum.UNDEAD, slot(2), IntValue.Constant(0)))

        "BG37_170" -> {
            val attack = machine.number(card.ref, "ATK")
            val health = Math.subtractExact(machine.number(card.ref, "HEALTH"), machine.number(card.ref, "DAMAGE"))
            listOf(
                Effect.ModifyStats(
                    self, IntValue.Constant(Math.multiplyExact(attack, copies)),
                    IntValue.Constant(Math.multiplyExact(health, copies))
                )
            )
        }

        "BG37_180" -> observedMissionRewards(machine, context, copies * 2, "磁力机械") {
            it.baseTags["MAGNETIC"] == "1" && it.baseTags["PREMIUM"] != "1" &&
                    ResolutionQuery.includesRace(it.baseRaces.orEmpty(), CardRaceEnum.MECHANICAL)
        }

        "BG37_314" -> listOf(Effect.RaiseTavernGoldCap(slot(2)))
        "BG37_324" -> observedMissionRewards(machine, context, copies, "等级7的随从") {
            it.baseTags["TECH_LEVEL"] == "7" && it.baseTags["PREMIUM"] != "1"
        }

        "BG37_400" -> listOf(
            Effect.ModifyStats(
                EntitySelector.Minions(SideEnum.FRIENDLY), slot(2), slot(3),
                duration = EffectDurationEnum.THROUGH_TAVERN_COMBAT
            )
        )

        "BG37_516" -> listOf(Effect.IncreaseTavernSpellStats(slot(3), slot(4)))
        "BG37_863" -> listOf(Effect.AddToHand("BGS_Treasures_030", copies))
        "BG37_886" -> listOf(Effect.AddToHand("BG26_175", copies))
        else -> throw UnsupportedMechanic("缺少酒馆使命奖励：$cardId")
    }
    machine.pushProgram(EffectProgram(rewards), context)
}

private fun observedMissionRewards(
    machine: ResolutionMachine,
    context: AbilityContext,
    count: Int,
    description: String,
    accepts: (CardRuleDefinition) -> Boolean,
): List<Effect> {
    val gained = minOf(count, missionHandSpace(machine, context.controllerId))
    if (gained == 0) return emptyList()
    val response = machine.currentEffectInformation(
        "tavern:mission-reward:${context.source}",
        "需要实际入手的 $gained 张${description}卡号，按入手顺序用逗号分隔"
    )
    val ids = response.split(',').map(String::trim)
    if (ids.size != gained || ids.any { id ->
            machine.rules[id]?.let { it.baseTags["CARDTYPE"] == "MINION" && accepts(it) } != true
        }) throw UnsupportedMechanic("使命奖励需要 $gained 张符合条件的${description}")
    return ids.map { Effect.AddToHand(it) }
}

private fun missionHandSpace(machine: ResolutionMachine, playerId: Int): Int {
    val player = machine.work.freeze().player(playerId)
        ?: throw RequiredInformation("player:$playerId", "缺少使命随从的控制者")
    return (machine.number(player.ref, "MAXHANDSIZE") - machine.work.zone(playerId, "HAND").size).coerceAtLeast(0)
}

internal fun gainGoldenTavernDemon(machine: ResolutionMachine, context: AbilityContext, gain: (String) -> SimEntityRef?) {
    val owner = context.controllerId
    if (missionHandSpace(machine, owner) == 0) return
    val state = machine.work.freeze()
    val pool = state.recruit?.pool ?: state.tavernCombatOrigins?.pool(owner)
    val source = machine.work.entity(context.source).cardId
    fun eligible(base: CardRuleDefinition) = base.baseTags["CARDTYPE"] == "MINION" && base.cardId != source &&
        base.tavernGoldenCardId != source && ResolutionQuery.includesRace(base.baseRaces.orEmpty(), CardRaceEnum.DEMON)
    val candidates = pool?.cards?.keys?.mapNotNull { id ->
        val rule = machine.rules[id] ?: throw UnsupportedMechanic("金色恶魔候选缺少随从定义：$id")
        rule.tavernGoldenCardId?.takeIf { eligible(rule) }
    }?.toSet()
    if (candidates?.isEmpty() == true) return
    val id = candidates?.singleOrNull() ?: machine.currentEffectInformation("tavern:golden-demon:${context.source}",
        "需要本次实际获得的金色恶魔卡号" + (candidates?.sorted()?.joinToString(prefix = "，候选为 ") ?: "。本局无候选时提供空字符串")).trim()
    if (candidates == null && id.isEmpty()) return
    val golden = machine.rules[id]
    val base = golden?.baseTags?.get("TAVERN_BASE_CARD_ID")?.let { machine.rules[it] }
    if (golden?.baseTags?.get("PREMIUM") != "1" || base == null || base.tavernGoldenCardId != id || !eligible(base) ||
        (candidates != null && id !in candidates) || (candidates == null && base.baseTags["1456"] != "1"))
        throw UnsupportedMechanic("使命奖励需要本局可生成的金色恶魔：$id")
    val ref = gain(id) ?: return
    machine.work.set(ref, "COST", 0)
    TavernTriples.markGeneratedReward(machine.work, ref)
    if (pool != null) {
        machine.work.set(ref, "TAVERN_GOLDEN_REWARD_BASE", base.cardId)
        reserveGoldenDemon(machine, ref)
    }
}

internal fun reserveGoldenDemon(machine: ResolutionMachine, ref: SimEntityRef) {
    val work = machine.work
    val recruit = work.recruit ?: return
    val base = work.entity(ref).tags["TAVERN_GOLDEN_REWARD_BASE"] ?: return
    val pool = recruit.pool ?: return
    val available = pool.available[base] ?: throw UnsupportedMechanic("使命奖励与招募卡池不符：$base")
    val copies = if (available == 0) 0 else
        machine.currentEffectInformation("tavern:golden-demon-reservation:$ref", "需要此金色恶魔实际占用的普通副本数（0 至 ${minOf(3, available)}）")
            .toIntOrNull()?.takeIf { it in 0..minOf(3, available) } ?: throw UnsupportedMechanic("金色恶魔占用的副本数与卡池不符")
    if (copies > 0) {
        work.recruit = recruit.copy(pool = pool.withInventory(pool.available + (base to available - copies),
            pool.reservations + (ref to List(copies) { base })))
    }
}

internal fun tavernTribeAura(race: CardRaceEnum, modifiers: Map<String, Int>): EnchantmentDefinition {
    val id = "tavern-tribe-stats-${race.name}"
    val effect = EnchantmentDefinition(id, modifiers)
    val targets = listOf(
        EntitySelector.Minions(SideEnum.FRIENDLY),
        EntitySelector.InZone("HAND"),
        EntitySelector.InZone("DECK"),
        EntitySelector.Conditional(RuleCondition.InFriendlyRecruit, EntitySelector.TavernMinions)
    )
    val abilities = targets.mapIndexed { index, selector ->
        val recipients = EntitySelector.Filtered(selector, RuleCondition.HasRace(EntitySelector.Self, race))
        AbilityDefinition("$id-$index", AbilityKindEnum.AURA, aura = AuraDefinition(recipients, effect))
    }
    return EnchantmentDefinition(id, abilities = abilities, removableBySilence = false)
}
