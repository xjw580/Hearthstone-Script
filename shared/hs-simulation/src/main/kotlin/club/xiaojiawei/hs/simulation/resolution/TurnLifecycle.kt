package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 回合边界的状态转换；效果、触发与死亡检查仍交给统一结算栈。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class TurnLifecycle(private val machine: ResolutionMachine) {
    private val work get() = machine.work

    fun step(value: String, next: String) {
        work.step = value
        work.entities.values.singleOrNull { it.tags["CARDTYPE"] == "GAME" }?.let {
            work.set(it.ref, "STEP", value)
            work.set(it.ref, "NEXT_STEP", next)
        }
        machine.record("回合阶段：$value")
    }

    fun cleanup(playerId: Int) {
        step("MAIN_CLEANUP", "MAIN_NEXT")
        EffectExecutor(machine).expireTurn()
        val copies = work.zone(playerId, "HAND").filter { it.turnState.echoCopy }
        for (card in copies) work.replace(card.copy(tags = card.tags + mapOf("ZONE" to "GRAVEYARD", "ZONE_POSITION" to "0")))
        if (copies.isNotEmpty()) work.compact(playerId, "HAND")
        val player = player(playerId)
        work.set(player.ref, "TEMP_RESOURCES", 0)
        work.set(player.ref, "COMBO_ACTIVE", 0)
        for (entity in work.zone(playerId, "PLAY").toList()) {
            work.set(entity.ref, "JUST_PLAYED", 0)
            if (entity.tags["CARDTYPE"] == "WEAPON") work.set(entity.ref, "EXHAUSTED", 1)
            if (entity.number("FROZEN")?.let { it > 0 } == true) {
                if (machine.options.skipUnsupported && entity.turnState.thawAtTurnEnd == null) continue
                val thaw = entity.turnState.thawAtTurnEnd
                    ?: machine.informationValue("thaw:${entity.ref}", "冻结来源缺少本回合是否应解冻的信息").toBooleanStrict()
                if (thaw) work.set(entity.ref, "FROZEN", 0)
                work.replace(work.entity(entity.ref).copy(turnState = entity.turnState.copy(thawAtTurnEnd = null)))
            }
        }
    }

    fun switchPlayer(outgoing: Int): Int {
        step("MAIN_NEXT", "MAIN_READY")
        val players = work.entities.values.filter { it.tags["PLAYER_ID"] != null }
        if (players.size != 2) throw UnsupportedMechanic("跨回合结算需要两个玩家实体")
        val incoming = players.single { it.tags["PLAYER_ID"] != outgoing.toString() }
        val incomingId = machine.number(incoming.ref, "PLAYER_ID")
        val previousTurn = work.turn
            ?: machine.informationValue("turn:global", "跨回合结算需要当前全局回合数").toInt()
        work.turn = Math.addExact(previousTurn, 1)
        changeWeaponAttack(outgoing, -1)
        work.currentPlayerId = incomingId
        changeWeaponAttack(incomingId, 1)
        for (player in players) work.set(player.ref, "CURRENT_PLAYER", if (player.ref == incoming.ref) 1 else 0)
        work.set(incoming.ref, "TURN", Math.addExact(machine.number(incoming.ref, "TURN"), 1))
        work.entities.values.singleOrNull { it.tags["CARDTYPE"] == "GAME" }?.let { work.set(it.ref, "TURN", work.turn!!) }
        incrementAge("HAND", "NUM_TURNS_IN_HAND")
        return incomingId
    }

    fun ready(playerId: Int) {
        step("MAIN_READY", "MAIN_START_TRIGGERS")
        val player = player(playerId)
        val maximum = machine.number(player.ref, "MAXRESOURCES")
        val total = minOf(maximum, Math.addExact(machine.number(player.ref, "RESOURCES"), 1))
        val owed = machine.number(player.ref, "OVERLOAD_OWED")
        work.set(player.ref, "RESOURCES", total)
        work.set(player.ref, "RESOURCES_USED", owed)
        work.set(player.ref, "TEMP_RESOURCES", 0)
        work.set(player.ref, "OVERLOAD_LOCKED", owed)
        work.set(player.ref, "OVERLOAD_OWED", 0)
        for (owner in work.entities.values.filter { it.tags["PLAYER_ID"] != null }) {
            work.replace(owner.copy(turnState = owner.turnState.copy(heroGainedArmor = false, heroArmorChanged = false)))
            work.set(owner.ref, "NUM_CARDS_DRAWN_THIS_TURN", 0)
            work.set(owner.ref, "NUM_MINIONS_KILLED_THIS_TURN", 0)
        }
        for (tag in turnCounters) work.set(player.ref, tag, 0)
        incrementAge("PLAY", "NUM_TURNS_IN_PLAY")
        for (entity in work.entities.values.filter { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" }) {
            if (entity.controllerId != playerId) work.set(entity.ref, "NUM_ATTACKS_THIS_TURN", 0)
        }
        for (entity in work.zone(playerId, "PLAY").toList()) {
            when (entity.tags["CARDTYPE"]) {
                "HERO", "MINION" -> {
                    work.replace(entity.copy(tags = entity.tags + mapOf(
                        "NUM_ATTACKS_THIS_TURN" to "0", "EXHAUSTED" to "0", "JUST_PLAYED" to "0"),
                        turnState = entity.turnState.copy(attackEntryRestricted = false)))
                    work.replace(work.entity(entity.ref).copy(turnState = entity.turnState.copy(
                        thawAtTurnEnd = if ((entity.number("FROZEN") ?: 0) > 0) true else null,
                        attackEntryRestricted = false)))
                }
                "WEAPON" -> work.set(entity.ref, "EXHAUSTED", 0)
                "HERO_POWER" -> {
                    work.set(entity.ref, "EXHAUSTED", 0)
                    work.set(entity.ref, "HEROPOWER_ACTIVATIONS_THIS_TURN", 0)
                }
                "LOCATION" -> {
                    if (entity.tags["LOCATION_ACTION_COOLDOWN"] == "1") {
                        val remaining = entity.turnState.locationRefreshesRemaining
                            ?: machine.informationValue("location:${entity.ref}", "闭合地标缺少剩余己方回合刷新次数").toInt()
                        require(remaining > 0) { "闭合地标的剩余刷新次数必须为正数" }
                        val next = remaining - 1
                        work.set(entity.ref, "LOCATION_ACTION_COOLDOWN", if (next == 0) 0 else 1)
                        work.set(entity.ref, "EXHAUSTED", if (next == 0) 0 else 1)
                        work.replace(work.entity(entity.ref).copy(turnState = entity.turnState.copy(locationRefreshesRemaining = next)))
                    } else work.set(entity.ref, "EXHAUSTED", 0)
                }
            }
        }
    }

    private fun changeWeaponAttack(playerId: Int, sign: Int) {
        val attack = work.zone(playerId, "PLAY").filter { it.tags["CARDTYPE"] == "WEAPON" }
            .sumOf { machine.number(it.ref, "ATK") }
        if (attack != 0) {
            val hero = hero(playerId)
            work.set(hero.ref, "ATK", Math.addExact(machine.rawNumber(hero.ref, "ATK"), sign * attack))
        }
    }

    private fun incrementAge(zone: String, tag: String) {
        for (entity in work.entities.values.filter { it.zone == zone }) {
            entity.number(tag)?.let { work.set(entity.ref, tag, Math.addExact(it, 1)) }
        }
    }

    private fun player(id: Int) = work.freeze().player(id)
        ?: throw RequiredInformation("player:$id", "缺少玩家实体：$id")
    private fun hero(id: Int) = work.zone(id, "PLAY").singleOrNull { it.tags["CARDTYPE"] == "HERO" }
        ?: throw RequiredInformation("hero:$id", "缺少玩家英雄：$id")

    private companion object {
        val turnCounters = listOf("COMBO_ACTIVE", "NUM_CARDS_PLAYED_THIS_TURN", "NUM_MINIONS_PLAYED_THIS_TURN",
            "NUM_SPELLS_PLAYED_THIS_TURN", "NUM_OPTIONS_PLAYED_THIS_TURN", "NUM_HERO_POWER_USES_THIS_TURN")
    }
}
