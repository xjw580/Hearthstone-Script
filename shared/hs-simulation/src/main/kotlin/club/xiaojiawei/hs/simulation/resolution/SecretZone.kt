package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 奥秘的挂置、揭示和离场结算
 * @author 肖嘉威
 * @date 2026/11/21 16:07
 */
internal object SecretZone {
    fun isSecret(card: SimEntity, rules: RuleSet): Boolean = card.tags["CARDTYPE"] == "SPELL" &&
            (card.tags["SECRET"] ?: rules.find(card.cardId)?.baseTags?.get("SECRET")) == "1"

    fun slots(controller: Int?, entities: Collection<SimEntity>) =
        entities.filter { it.controllerId == controller && it.zone == "SECRET" && it.tags["CARDTYPE"] != "ENCHANTMENT" }

    fun hasRoom(cardId: String?, slots: List<SimEntity>, identity: (SimEntity) -> String): Boolean {
        if (slots.size >= 5) return false
        fun family(id: String) = id.removePrefix("CORE_").removePrefix("VAN_")
        val secret = family(requireNotNull(cardId))
        return slots.none { it.tags["SECRET"] != "0" && family(it.cardId ?: identity(it)) == secret }
    }

    fun hasRoom(card: SimEntity, entities: Collection<SimEntity>, identity: (SimEntity) -> String): Boolean =
        hasRoom(card.cardId, slots(card.controllerId, entities), identity)

    fun canPlay(card: SimEntity, state: SimulationState, rules: RuleSet): Boolean =
        !isSecret(card, rules) || hasRoom(card, state.entities.values) {
            throw RequiredInformation("card:${it.ref}", "挂置奥秘需要己方已有奥秘的卡牌身份")
        }

    fun hasRoom(machine: ResolutionMachine, card: SimEntity): Boolean = hasRoom(card, machine.work.entities.values) {
        machine.informationValue("card:${it.ref}", "挂置奥秘需要己方已有奥秘的卡牌身份")
    }

    fun set(machine: ResolutionMachine, card: SimEntity) {
        val work = machine.work
        val player = machine.controller(card.ref)
        val position = work.zone(player, "SECRET").count { it.tags["CARDTYPE"] != "ENCHANTMENT" } + 1
        work.replace(
            card.copy(
                tags = card.tags + mapOf("ZONE" to "SECRET", "ZONE_POSITION" to position.toString()),
                enteredOrder = work.nextAbilityId++
            )
        )
    }

    fun reveal(machine: ResolutionMachine, card: SimEntity) {
        val hidden = LastKnownEntity(card, card.position, card.controllerId)
        machine.emit(EventKindEnum.SECRET_REVEALED, card.ref, card.ref, lastKnown = hidden)
    }

    fun finish(machine: ResolutionMachine, ref: SimEntityRef) {
        val card = machine.work.entity(ref)
        if (card.zone != "SECRET") return
        machine.work.replace(card.copy(tags = card.tags + mapOf("ZONE" to "GRAVEYARD", "ZONE_POSITION" to "0")))
        machine.work.compact(machine.controller(ref), "SECRET")
    }
}
