package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.DamageKindEnum
import club.xiaojiawei.hs.sdk.cards.EventKindEnum
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimEntityRef
import club.xiaojiawei.hs.sdk.cards.SimulationAction
import club.xiaojiawei.hs.sdk.cards.isTavernGhostHero
import club.xiaojiawei.hs.sdk.cards.tavernCombatResult

/**
 * 酒馆双方阵容的自动攻击轮换。
 * @author 肖嘉威
 * @date 2026/12/2 01:15
 */
internal class TavernCombat private constructor(
    private val attacking: Side,
    private val defending: Side,
    private val previousSidePassed: Boolean = false,
    private val opening: Boolean = false,
) {
    private data class Side(
        val playerId: Int,
        val attackedThrough: List<SimEntityRef> = emptyList(),
        val attacks: Int = 0,
    )

    companion object {
        fun settle(machine: ResolutionMachine, damageCap: Int?) {
            if (damageCap != null && damageCap < 0) throw UnsupportedMechanic("酒馆战斗伤害上限不能为负数")
            val state = machine.work.freeze()
            val result = state.tavernCombatResult()?.takeIf { state.step == "MAIN_CLEANUP" }
                ?: throw UnsupportedMechanic("结算英雄伤害需要本场酒馆自动战斗的结束状态")
            machine.work = ResolutionState(state.copy(result), machine.rules, machine.options.skipUnsupported)
            TurnLifecycle(machine).step("MAIN_NEXT", "MAIN_START_TRIGGERS")
            val winner = result.winnerId ?: return
            val player = state.player(winner) ?: throw UnsupportedMechanic("胜方缺少唯一的酒馆玩家实体")
            val heroes = state.entities.values.filter { it.zone == "PLAY" && it.tags["CARDTYPE"] == "HERO" }
            val attacker = heroes.singleOrNull { it.controllerId == winner }
            val target = heroes.singleOrNull { it.controllerId != winner }
            if (heroes.size != 2 || attacker == null || target?.controllerId == null || state.player(target.controllerId!!) == null)
                throw UnsupportedMechanic("结算酒馆英雄承伤需要双方玩家各自的战场英雄")
            if (target.isTavernGhostHero) return
            val tier = machine.number(player.ref, "PLAYER_TECH_LEVEL")
            val stars = result.survivors.map { machine.number(it.ref, "TECH_LEVEL") }
            if (tier <= 0 || stars.any { it < 0 }) throw UnsupportedMechanic("胜方酒馆等级必须为正数，幸存随从星级不能为负数")
            val total = tier.toLong() + stars.sumOf { it.toLong() }
            val damage = total.coerceAtMost(damageCap?.toLong() ?: Int.MAX_VALUE.toLong()).toInt()
            EffectExecutor(machine).damage(
                listOf(target.ref), damage, DamageKindEnum.COMBAT,
                AbilityContext(machine.work.freeze(), attacker.ref, winner)
            )
        }

        fun start(machine: ResolutionMachine, action: SimulationAction.TavernCombat): TavernCombat {
            val work = machine.work
            val ids = setOf(action.playerId, action.opponentId)
            val players = work.entities.values.filter { it.tags["CARDTYPE"] == "PLAYER" }
            if (work.step != "MAIN_START_TRIGGERS" || work.recruit != null ||
                work.entities.values.singleOrNull { it.tags["CARDTYPE"] == "GAME" }?.tags?.get("BACON_IN_COMBAT_PHASE") != "1" ||
                ids.size != 2 || players.size != 2 || players.map { it.number("PLAYER_ID") }.toSet() != ids ||
                players.any { it.number("BACON_DUMMY_PLAYER") == 1 }
            )
                throw UnsupportedMechanic("自动战斗需要独立的战斗开始状态及双方玩家")
            if (work.entities.values.any { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" && it.controllerId !in ids })
                throw UnsupportedMechanic("战斗随从必须属于参与本场战斗的玩家")
            val friendly = board(machine, action.playerId).size
            val enemy = board(machine, action.opponentId).size
            val first = friendly > enemy || friendly == enemy && (friendly == 0 ||
                    machine.randomOutcome(listOf(1.0, 1.0), "酒馆战斗先攻方") == 0)
            TavernDeity.startCombat(machine)
            TurnLifecycle(machine).step("MAIN_ACTION", "MAIN_CLEANUP")
            val player = Side(action.playerId)
            val opponent = Side(action.opponentId)
            return if (first) TavernCombat(player, opponent, opening = true) else TavernCombat(
                opponent,
                player,
                opening = true
            )
        }

        private fun board(machine: ResolutionMachine, playerId: Int): List<SimEntity> {
            val minions = machine.work.zone(playerId, "PLAY").filter { it.tags["CARDTYPE"] == "MINION" }
            val sorted = minions.sortedBy { machine.number(it.ref, "ZONE_POSITION") }
            if (sorted.size > 7 || sorted.withIndex().any { (index, entity) -> entity.position != index + 1 })
                throw UnsupportedMechanic("酒馆战斗需要连续且不重复的随从站位")
            return sorted.filter { (it.number("DORMANT") ?: 0) == 0 }
        }
    }

    fun advance(machine: ResolutionMachine, enqueue: (TavernCombat) -> Unit) {
        val allies = board(machine, attacking.playerId)
        val enemies = board(machine, defending.playerId)
        if (opening) {
            val sources = (allies + enemies).mapNotNull { source ->
                val abilities = source.abilities.filter {
                    it.enabled && it.definition.trigger?.event == EventKindEnum.TAVERN_COMBAT_STARTED && "PLAY" in it.definition.activeZones
                }
                if (abilities.isEmpty()) null else source.copy(abilities = abilities)
            }
            if (sources.isNotEmpty()) {
                enqueue(TavernCombat(attacking, defending))
                machine.enqueueTavernOpeners(sources)
                return
            }
        }
        if (allies.isEmpty() || enemies.isEmpty()) {
            machine.endTavernCombat()
            return
        }
        val targets = enemies.filter { entity ->
            listOf("STEALTH", "IMMUNE", "CANT_BE_ATTACKED", "UNTOUCHABLE").none { (entity.number(it) ?: 0) > 0 }
        }

        fun canAttack(entity: SimEntity): Boolean = machine.number(entity.ref, "ATK") > 0 &&
                listOf("CANT_ATTACK", "FROZEN", "UNTOUCHABLE").none { (entity.number(it) ?: 0) > 0 }

        val last = allies.firstOrNull { it.ref == attacking.attackedThrough.lastOrNull() }
        // 风怒的每一击重新选择目标。攻击者离场或失去额外攻击时立刻交给对方。
        val extra = attacking.attacks > 0
        val attacker = if (extra) last?.takeIf {
            attacking.attacks < attackLimit(it, machine.work.entities.values) && canAttack(it)
        } else {
            // 攻击者死亡后从其左侧最近的幸存随从之后继续，包括亡语和复生新占据的位置。
            val anchor = attacking.attackedThrough.asReversed().firstOrNull { ref -> allies.any { it.ref == ref } }
            val index = allies.indexOfFirst { it.ref == anchor } + 1
            (allies.drop(index) + allies.take(index)).firstOrNull(::canAttack)
        }
        if (attacker == null || targets.isEmpty()) {
            if (!extra && previousSidePassed) machine.endTavernCombat()
            else enqueue(TavernCombat(defending, attacking.copy(attacks = 0), previousSidePassed = !extra))
            return
        }
        val taunts = targets.filter { (it.number("TAUNT") ?: 0) > 0 }
        val candidates = taunts.ifEmpty { targets }
        val target = if (candidates.size == 1) candidates.single()
        else candidates[machine.randomOutcome(List(candidates.size) { 1.0 }, "酒馆攻击目标")]
        val next =
            Side(attacking.playerId, allies.take(allies.indexOf(attacker) + 1).map { it.ref }, attacking.attacks + 1)
        enqueue(TavernCombat(next, defending))
        EffectExecutor(machine).combat(attacker.ref, target.ref, forced = true)
    }
}
