package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆战斗中的神明唤醒与祭献进度。
 * @author 肖嘉威
 * @date 2026/12/2 17:26
 */
internal object TavernDeity {
    private const val SIGIL = "BG_OldGod"
    private val stats = listOf("BACON_EVOLUTION_CARD_OVERWRITE_ATK", "BACON_EVOLUTION_CARD_OVERWRITE_HEALTH")
    private val playerStats = listOf("BACON_OLD_GOD_ATTACK", "BACON_OLD_GOD_HEALTH")
    private val cards = mapOf(
        130610 to "BGFYM_000", 134633 to "BGFYM_000_G",
        132532 to "BGFYM_011", 134634 to "BGFYM_011_G",
        132510 to "BGFYM_009", 135991 to "BGFYM_009_G",
    )

    fun startCombat(machine: ResolutionMachine) {
        for (sigil in machine.work.entities.values.filter { it.cardId == SIGIL && it.zone == "SECRET" }) {
            val id = cardId(machine, sigil)
            val threshold = machine.rules[id]?.baseTags?.get("TAG_SCRIPT_DATA_NUM_1")?.toIntOrNull()
                ?: throw UnsupportedMechanic("神明缺少战斗唤醒阈值：$id")
            reset(machine, sigil, threshold)
        }
    }

    fun reset(machine: ResolutionMachine, sigil: SimEntity, remaining: Int) {
        if (remaining < 1) throw UnsupportedMechanic("神明唤醒需要正数祭献次数")
        machine.work.set(sigil.ref, "EXHAUSTED", 0)
        machine.work.set(sigil.ref, "TAG_SCRIPT_DATA_NUM_1", remaining)
    }

    fun grow(machine: ResolutionMachine, playerId: Int, attack: Int, health: Int) {
        val sigils = machine.work.zone(playerId, "SECRET").filter { it.cardId == SIGIL }
        if (sigils.isEmpty()) return
        val sigil = sigils.singleOrNull() ?: throw UnsupportedMechanic("同一玩家有多个神明印记")
        val owner = machine.work.freeze().player(playerId)
        for ((index, increase) in listOf(attack, health).withIndex()) {
            val tag = stats[index]
            val total = Math.addExact(machine.number(sigil.ref, tag), increase)
            machine.work.set(sigil.ref, tag, total)
            owner?.let { machine.work.set(it.ref, playerStats[index], total) }
        }
    }

    fun carryStats(machine: ResolutionMachine, combat: SimulationState, playerId: Int) {
        for (sigil in machine.work.zone(playerId, "SECRET").filter { it.cardId == SIGIL }) {
            val battle = combat.tavernCombatEntity(playerId, sigil.ref) ?: continue
            val owner = machine.work.freeze().player(playerId)
            for ((index, tag) in stats.withIndex()) battle.number(tag)?.let { total ->
                machine.work.set(sigil.ref, tag, total)
                owner?.let { machine.work.set(it.ref, playerStats[index], total) }
            }
        }
    }

    fun sigilForDeath(machine: ResolutionMachine, event: SimulationEvent): SimEntity? {
        if (event.kind != EventKindEnum.DIED || machine.work.step != "MAIN_ACTION" || machine.work.recruit != null) return null
        val dead = event.lastKnown ?: return null
        if (dead.entity.tags["CARDTYPE"] != "MINION") return null
        val owner = dead.controllerId ?: return null
        val sigils = machine.work.zone(owner, "SECRET").filter { it.cardId == SIGIL }
        if (sigils.isEmpty() || !machine.work.isTavernPlayer(owner)) return null
        return sigils.singleOrNull() ?: throw UnsupportedMechanic("同一参战玩家有多个神明印记")
    }

    fun isAberration(machine: ResolutionMachine, event: SimulationEvent): Boolean {
        val dead = event.lastKnown ?: return false
        if (dead.entity.tags["CARDTYPE"] != "MINION" || dead.entity.cardId in cards.values ||
            dead.entity.number("BACON_OLD_GOD") == 1
        ) return false
        val context = deathContext(machine, event)
        return machine.query(context)
            .matches(RuleCondition.HasRace(EntitySelector.Ref(dead.entity.ref), CardRaceEnum.ABERRATION))
    }

    fun advance(machine: ResolutionMachine, sigil: SimEntity, event: SimulationEvent): Boolean {
        if (machine.number(sigil.ref, "EXHAUSTED") == 1 || !isAberration(machine, event)) return false
        val remaining = machine.number(sigil.ref, "TAG_SCRIPT_DATA_NUM_1")
        if (remaining < 1) throw UnsupportedMechanic("神明印记的剩余祭献次数无效：$remaining")
        machine.work.set(sigil.ref, "TAG_SCRIPT_DATA_NUM_1", remaining - 1)
        if (remaining > 1) return false
        machine.work.set(sigil.ref, "EXHAUSTED", 1)
        val player = machine.controller(sigil.ref)
        val executor = EffectExecutor(machine)
        val id = cardId(machine, sigil)
        if (!executor.hasSummonSpace(player, machine.work.freeze().boardSize(player), id)) return false
        val position = machine.query(deathContext(machine, event)).value(IntValue.DeathrattleSummonPosition)
        val card = executor.create(id, player)
        val tags = card.tags + mapOf(
            "ATK" to machine.number(sigil.ref, "BACON_EVOLUTION_CARD_OVERWRITE_ATK").toString(),
            "HEALTH" to machine.number(sigil.ref, "BACON_EVOLUTION_CARD_OVERWRITE_HEALTH").toString(),
            "BACON_OLD_GOD" to "1",
        )
        executor.place(card.copy(tags = tags), player, position, emitSummon = true)
        machine.emit(EventKindEnum.AWAKENED, card.ref, card.ref)
        return true
    }

    private fun cardId(machine: ResolutionMachine, sigil: SimEntity): String {
        val dbfId = machine.number(sigil.ref, "BACON_EVOLUTION_CARD_ID")
        return cards[dbfId] ?: throw UnsupportedMechanic("未识别的神明卡牌：$dbfId")
    }

    private fun deathContext(machine: ResolutionMachine, event: SimulationEvent): AbilityContext {
        val dead = requireNotNull(event.lastKnown)
        return AbilityContext(
            machine.work.freeze(),
            dead.entity.ref,
            requireNotNull(dead.controllerId),
            event = event,
            lastKnown = dead
        )
    }
}
