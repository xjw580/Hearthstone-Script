package club.xiaojiawei.hs.simulation.search

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.*
import kotlin.math.max
import kotlin.math.tanh

/**
 * 当前回合搜索模型；动作枚举和结算统一使用能力引擎，评分不修改模拟事实。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class CurrentTurnModel(
    private val simulation: SimulationService,
    private val rules: RuleSet,
) : SearchModel {
    override fun branch(observation: GameSnapshot, seed: Long) =
        simulation.open(observation, rules, SimulationOptions(seed = seed, traceEnabled = false, turnTransition = TurnTransitionModeEnum.CURRENT_TURN, skipUnsupported = true))

    override fun utility(simulated: SimulationState, playerId: Int): Double {
        val players = simulated.entities.values.filter { "PLAYER_ID" in it.tags }
        if (players.any { it.tags["PLAYSTATE"] == "TIED" }) return 0.0
        val ownLost = players.any { it.tags["PLAYER_ID"] == playerId.toString() && (it.tags["PLAYSTATE"] == "LOST" || it.tags["PLAYSTATE"] == "CONCEDED") ||
            it.tags["PLAYER_ID"] != playerId.toString() && it.tags["PLAYSTATE"] == "WON" }
        val enemyLost = players.any { it.tags["PLAYER_ID"] != playerId.toString() && (it.tags["PLAYSTATE"] == "LOST" || it.tags["PLAYSTATE"] == "CONCEDED") ||
            it.tags["PLAYER_ID"] == playerId.toString() && it.tags["PLAYSTATE"] == "WON" }
        if (ownLost || enemyLost) return if (ownLost == enemyLost) 0.0 else if (ownLost) -1.0 else 1.0
        // 观测可能保留已替换的旧英雄；只有当前在场英雄参与生命评分。
        val heroes = simulated.entities.values.filter { it.tags["CARDTYPE"] == "HERO" && it.zone == "PLAY" }
        val dead = heroes.filter { hero ->
            val health = hero.number("HEALTH")
            val damage = hero.number("DAMAGE")
            hero.controllerId != null && health != null && damage != null && health <= damage
        }
        if (dead.isNotEmpty()) {
            val ownDead = dead.any { it.controllerId == playerId }
            val enemyDead = dead.any { it.controllerId != playerId }
            return if (ownDead == enemyDead) 0.0 else if (ownDead) -1.0 else 1.0
        }
        var value = 0.0
        for (entity in simulated.entities.values) {
            val controller = entity.controllerId ?: continue
            val sign = if (controller == playerId) 1 else -1
            when (entity.tags["CARDTYPE"]) {
                "HERO" -> if (entity.zone == "PLAY") {
                    val health = entity.number("HEALTH")
                    val damage = entity.number("DAMAGE")
                    if (health != null && damage != null) value += sign * (health - damage)
                    entity.number("ARMOR")?.let { value += sign * it }
                }
                "MINION" -> if (entity.zone == "PLAY") {
                    entity.number("ATK")?.let { value += sign * it * 1.5 }
                    val health = entity.number("HEALTH")
                    val damage = entity.number("DAMAGE")
                    if (health != null && damage != null) value += sign * max(0, health - damage)
                    if (entity.number("DIVINE_SHIELD") == 1) value += sign * 2
                    if (entity.number("TAUNT")?.let { it > 0 } == true) value += sign
                } else if (entity.zone == "HAND") value += sign * 1.5
                else -> if (entity.zone == "HAND") value += sign * 1.5
            }
        }
        return tanh(value / 45.0).coerceIn(-0.99, 0.99)
    }

}
