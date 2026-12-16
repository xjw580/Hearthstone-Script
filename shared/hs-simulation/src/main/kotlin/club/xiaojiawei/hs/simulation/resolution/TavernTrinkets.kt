package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 招募阶段的饰品选择与槽位替换
 * @author 肖嘉威
 * @date 2026/11/21 16:24
 */
internal object TavernTrinkets {
    const val shopPrefix = "tavern:trinkets:greater:"

    fun openGreater(machine: ResolutionMachine, power: SimEntity) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val fields = machine.offerFields(shopPrefix + power.ref,
            "提供藏品增生的大型饰品卡号 cards 和实际售价 costs，两组数据均按候选顺序以逗号分隔。")
        val cards = fields["cards"]?.split(',')?.map(String::trim).orEmpty()
        val costs = fields["costs"]?.split(',')?.map { it.trim().toIntOrNull()?.takeIf { cost -> cost >= 0 } }.orEmpty()
        if (cards.isEmpty() || cards.size != costs.size || costs.any { it == null })
            throw UnsupportedMechanic("每个大型饰品均需提供非负售价")
        val offers = cards.mapIndexed { index, id ->
            val rule = machine.rules[id] ?: throw UnsupportedMechanic("卡库缺少大型饰品：$id")
            if (rule.tavernTrinketDbfId == null || rule.baseTags["SPELL_SCHOOL"] != "12")
                throw UnsupportedMechanic("候选不属于大型饰品：$id")
            val ref = work.newReference()
            work.replace(SimEntity(ref, id, rule.baseTags + mapOf("ZONE" to "SETASIDE", "ZONE_POSITION" to "0",
                "CONTROLLER" to recruit.playerId.toString(), "COST" to requireNotNull(costs[index]).toString())))
            recruit.actionId(ref)
        }
        val offer = ChoiceSnapshot(offers.first(), recruit.playerId, recruit.actionId(power.ref), offers, emptyList(),
            1, 1, ChoiceStatusEnum.OFFERED, ChoiceMetadata("GENERAL", null, null, ChoiceVisibilityEnum.SHOWN))
        work.recruit = recruit.copy(trinketOffer = offer)
    }

    private val heroTags = mapOf("BG30_Trinket_1st" to "BACON_FIRST_TRINKET_DATABASE_ID",
        "BG30_Trinket_2nd" to "BACON_SECOND_TRINKET_DATABASE_ID",
        "BG32_HERO_002p" to "BACON_HEROPOWER_TRINKET_DATABASE_ID")

    private fun tracksLastTavernSpell(slot: SimEntity) = slot.tags["CARDTYPE"] == "BATTLEGROUND_TRINKET" &&
            slot.abilities.any { ability -> ability.definition.program.effects.any { it is Effect.CopyLastTavernSpell } }

    fun recordTavernSpell(machine: ResolutionMachine, owner: SimEntity, playerId: Int, dbfId: Int) {
        machine.work.set(owner.ref, "3927", dbfId)
        for (slot in machine.work.zone(playerId, "PLAY").filter(::tracksLastTavernSpell))
            machine.work.set(slot.ref, "BACON_EVOLUTION_CARD_ID", dbfId)
    }

    fun offer(snapshot: GameSnapshot, player: Int): ChoiceSnapshot? {
        val offerings = snapshot.choices.values.filter { it.status == ChoiceStatusEnum.OFFERED &&
                (it.playerId == player || it.metadata.visibility == ChoiceVisibilityEnum.SHOWN) }
        val request = offerings.singleOrNull() ?: return null
        val slot = request.sourceEntityId?.let(snapshot.entities::get) ?: return null
        if (request.playerId != player || request.kind != ChoiceKindEnum.GENERAL ||
            slot.cardId !in heroTags || slot.controllerId != player || slot.zone != ZoneEnum.PLAY ||
            slot.cardType != (if (slot.cardId == "BG32_HERO_002p") CardTypeEnum.HERO_POWER else CardTypeEnum.BATTLEGROUND_TRINKET) ||
            snapshot.step != "MAIN_START_TRIGGERS") return null
        if (request.metadata.visibility != ChoiceVisibilityEnum.SHOWN || request.minChoices != 1 ||
            request.maxChoices != 1 || request.chosenEntityIds.isNotEmpty() ||
            request.offeredEntityIds.isEmpty() || request.offeredEntityIds.any { id ->
                val option = snapshot.entities[id]
                option?.cardType != CardTypeEnum.BATTLEGROUND_TRINKET || option.cardId.isBlank() ||
                        option.controllerId != player || option.zone != ZoneEnum.SETASIDE
            }) throw RequiredInformation("tavern:trinkets", "需要此饰品槽位的完整单选候选实体")
        return request
    }

    fun displayed(offer: ChoiceSnapshot?, ref: SimEntityRef, zone: String?): Boolean {
        if (offer == null || ref !is SimEntityRef.Observed) return false
        return if (offer.status == ChoiceStatusEnum.OFFERED)
            ref.entityId == offer.sourceEntityId || zone == "SETASIDE" && ref.entityId in offer.offeredEntityIds
        else zone == "REMOVEDFROMGAME" && ref.entityId in offer.offeredEntityIds
    }

    fun candidates(state: SimulationState, offer: ChoiceSnapshot, rules: RuleSet): List<GameAction.Choose> {
        if (offer.status != ChoiceStatusEnum.OFFERED) return emptyList()
        val player = state.player(offer.playerId) ?: return emptyList()
        val recruit = requireNotNull(state.recruit)
        return offer.offeredEntityIds.mapNotNull { id ->
            val candidate = state.entity(recruit.reference(id)) ?: return@mapNotNull null
            val rule = rules.find(candidate.cardId) ?: return@mapNotNull null
            val price = candidate.number("COST") ?: 0
            if (rule.tavernTrinketDbfId == null || rule.unsupportedFeatures.isNotEmpty() ||
                candidate.zone != "SETASIDE" || candidate.controllerId != offer.playerId ||
                price < 0 || price > TavernShop.gold(player)) null
            else GameAction.Choose(offer.id, listOf(id))
        }
    }

    fun choose(machine: ResolutionMachine, recruit: RecruitState, action: GameAction.Choose) {
        val state = machine.work.freeze()
        val offer = requireNotNull(recruit.trinketOffer)
        if (state.currentPlayerId != offer.playerId || action !in candidates(state, offer, machine.rules))
            throw UnsupportedMechanic("当前饰品选择不包含该可购买候选")
        val slot = machine.work.entity(recruit.reference(requireNotNull(offer.sourceEntityId)))
        val heroTag = heroTags[slot.cardId] ?: throw UnsupportedMechanic("饰品槽位不是大小饰品商店")
        val candidate = machine.work.entity(recruit.reference(action.entityIds.single()))
        val rule = requireNotNull(machine.rules.find(candidate.cardId))
        val hero = machine.work.zone(offer.playerId, "PLAY").singleOrNull { it.tags["CARDTYPE"] == "HERO" }
            ?: throw RequiredInformation("tavern:hero", "记录饰品槽位需要当前玩家的英雄")
        val player = requireNotNull(state.player(offer.playerId))
        val price = candidate.number("COST") ?: 0
        if (price > 0) TavernShop.spend(machine, player, price)
        machine.work.set(hero.ref, heroTag, requireNotNull(rule.tavernTrinketDbfId))
        for (id in offer.offeredEntityIds) {
            val ref = recruit.reference(id)
            machine.work.set(ref, "ZONE", "REMOVEDFROMGAME")
            machine.work.set(ref, "ZONE_POSITION", 0)
        }
        val equipped = if (slot.tags["CARDTYPE"] == "HERO_POWER") candidate else slot
        val tags = rule.baseTags + candidate.tags.filterKeys { it.startsWith("TAG_SCRIPT_DATA_NUM_") } + mapOf(
            "ZONE" to "PLAY", "ZONE_POSITION" to (equipped.position ?: 0).toString(), "CONTROLLER" to offer.playerId.toString(),
            "BACON_TRINKET" to "1", "TIMES_BEEN_TRANSFORMED" to Math.incrementExact(equipped.number("TIMES_BEEN_TRANSFORMED") ?: 0).toString())
        machine.work.replace(SimEntity(equipped.ref, rule.cardId, tags,
            machine.work.instantiate(equipped.ref, rule.abilities), enteredOrder = equipped.enteredOrder))
        if (tracksLastTavernSpell(machine.work.entity(equipped.ref))) {
            val previous = player.number("3927") ?: candidate.number("BACON_EVOLUTION_CARD_ID")
            if (previous != null) machine.work.set(equipped.ref, "BACON_EVOLUTION_CARD_ID", previous)
        }
        val completed = ChoiceSnapshot(offer.id, offer.playerId, offer.sourceEntityId, offer.offeredEntityIds,
            action.entityIds, offer.minChoices, offer.maxChoices, ChoiceStatusEnum.COMPLETED, offer.metadata)
        machine.work.recruit = requireNotNull(machine.work.recruit).copy(actions = null,
            trinketOffer = completed.takeIf { candidate.ref is SimEntityRef.Observed })
        machine.emit(EventKindEnum.TRINKET_ACQUIRED, player.ref, equipped.ref)
    }
}
