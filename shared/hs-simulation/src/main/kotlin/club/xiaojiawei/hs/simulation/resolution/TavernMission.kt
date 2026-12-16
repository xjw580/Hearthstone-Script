package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.CardRuleDefinition
import club.xiaojiawei.hs.sdk.cards.CardScriptData
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EventKindEnum
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimulationEvent

/**
 * 酒馆随从的使命进度与完成条件
 * @author 肖嘉威
 * @date 2026/12/2 17:24
 */
internal object TavernMission {
    private const val REMAINING = "TAG_SCRIPT_DATA_NUM_1"
    private const val COMPLETE = "USE_ALTERNATE_CARD_TEXT"
    private val immediate = setOf("BG35_814", "BG30_103", "BG37_400", "BG37_314")

    fun importedStats(card: CardRuleDefinition?, observed: Map<String, String>): Map<String, String> {
        if (card == null || card.abilities.none { Effect.AdvanceTavernMission in it.program.effects }) return emptyMap()
        return buildMap {
            for ((index, id) in CardScriptData.tagIds.withIndex()) {
                val name = "TAG_SCRIPT_DATA_NUM_${index + 1}"
                val value = observed[name] ?: observed[id] ?: card.baseTags[name]?.takeIf {
                    index > 0 || card.cardId.removeSuffix("_G") in immediate
                }
                if (value != null) put(name, value)
            }
        }
    }

    fun matches(machine: ResolutionMachine, card: SimEntity, event: SimulationEvent, playerId: Int): Boolean {
        if ((card.number(COMPLETE) ?: card.number("955") ?: 0) != 0) return false
        val work = machine.work
        fun friendlyTarget() = (event.lastKnown?.takeIf { it.entity.ref == event.target }?.controllerId
            ?: event.target?.let(work.entities::get)?.controllerId) == playerId
        fun reachedAttackThreshold(attack: Int) = attack >= machine.number(card.ref, REMAINING)
        return when (card.cardId?.removeSuffix("_G")) {
            "BG30_103" -> event.kind == EventKindEnum.TAVERN_COMBAT_ENDED && card.zone == "PLAY"
            "BG35_814" -> event.target == card.ref && when (event.kind) {
                EventKindEnum.MINION_ATTACK_CHANGED -> reachedAttackThreshold(requireNotNull(event.amount))
                EventKindEnum.SUMMONED -> reachedAttackThreshold(machine.number(card.ref, "ATK"))
                else -> false
            }

            "BG36_763", "BG37_324" -> event.kind == EventKindEnum.DAMAGED && event.source == card.ref
            "BG37_863" -> event.kind == EventKindEnum.DAMAGED && event.target == card.ref
            "BG37_008" -> event.kind == EventKindEnum.ATTACK_DECLARED && event.target == card.ref
            "BG37_001" -> event.kind == EventKindEnum.TAVERN_CARD_BOUGHT &&
                    event.source?.let(work.entities::get)?.number("PLAYER_ID") == playerId

            "BG37_037" -> when (event.kind) {
                EventKindEnum.TAVERN_SPELL_CAST -> event.target == card.ref &&
                        event.source?.let(work.entities::get)?.controllerId == playerId

                EventKindEnum.BLOOD_GEM_PLAYED -> event.target == card.ref &&
                        event.source?.let(work.entities::get)?.let {
                            it.controllerId == playerId && !TavernBloodGems.isGem(it.cardId)
                        } == true

                else -> false
            }

            "BG37_042" -> event.kind == EventKindEnum.TAVERN_FRIENDLY_MINION_DIED && event.source == card.ref
            "BG37_170" -> event.kind == EventKindEnum.MAGNETIZED && event.target == card.ref
            "BG37_180" -> event.kind == EventKindEnum.DIVINE_SHIELD_LOST && friendlyTarget()
            "BG37_886" -> event.kind == EventKindEnum.BONUS_KEYWORD_GAINED && friendlyTarget()
            "BG37_516" -> event.kind == EventKindEnum.HAND_CARD_ADDED && friendlyTarget()
            "BG37_400" -> event.kind == EventKindEnum.SUMMONED && friendlyTarget() &&
                    work.zone(playerId, "PLAY").count { it.tags["CARDTYPE"] == "MINION" } ==
                    (work.freeze().player(playerId)?.number("MAX_SLOTS_PER_PLAYER_OVERRIDE")?.takeIf { it > 0 } ?: 7)

            "BG37_314" -> event.kind == EventKindEnum.TURN_ENDED &&
                    event.source?.let(work.entities::get)?.number("PLAYER_ID") == playerId &&
                    reachedAttackThreshold(machine.number(card.ref, "ATK"))

            else -> false
        }
    }

    fun advance(machine: ResolutionMachine, context: AbilityContext) {
        val card = machine.work.entity(context.source)
        val source = context.lastKnown?.entity
        if (source != null && source.cardId != card.cardId) return
        if ((card.number(COMPLETE) ?: card.number("955") ?: 0) != 0) return
        val event = context.event ?: throw UnsupportedMechanic("使命需要触发事件")
        val remainingAfter = if (card.cardId?.removeSuffix("_G") !in immediate) {
            val amount = when (event.kind) {
                EventKindEnum.DAMAGED, EventKindEnum.BONUS_KEYWORD_GAINED -> requireNotNull(event.amount)
                else -> 1
            }
            val remaining = machine.number(card.ref, REMAINING)
            if (remaining <= 0 || amount <= 0) return
            val next = (remaining - amount).coerceAtLeast(0)
            machine.work.set(card.ref, REMAINING, next)
            if ("2" in card.tags) machine.work.set(card.ref, "2", next)
            next
        } else null
        val completed = remainingAfter == null || remainingAfter == 0
        machine.work.recordCombatMission(context, remainingAfter, completed)
        if (!completed) return
        machine.work.set(card.ref, COMPLETE, 1)
        if ("955" in card.tags) machine.work.set(card.ref, "955", 1)
        rewardTavernMission(machine, context, card)
    }
}
