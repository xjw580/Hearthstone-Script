package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.PlayerId

/**
 * 单人酒馆大厅整轮战斗的招募交接结果
 * @author 肖嘉威
 * @date 2026/12/2 02:41
 */
class TavernLobbyRoundResult internal constructor(
    /**
     * 下一轮配对。已决出胜者时为空。
     */
    val next: TavernMatchmaking?,
    /**
     * 大厅唯一存活玩家。仍需继续对战时为空。
     */
    val winner: PlayerId?,
    actions: Map<PlayerId, SimulationAction.NextRecruit>,
) {
    /**
     * 各玩家应在其招募分支执行的战果交接动作，出局玩家排在存活玩家之前。
     * 使用共享卡池时按此顺序写入，使已出局玩家的副本可供新一轮商店抽取。
     */
    val actions = frozenMap(actions)
}

/**
 * 汇总本轮每场 SettleTavernCombat 的结果，并安排下一轮。standings 按大厅名次从高到低列出所有存活玩家。
 * 每场战斗只传入一次战果，包括与克尔苏加德的战斗。
 */
fun TavernMatchmaking.finishRound(combats: Collection<SimulationState>, standings: List<PlayerId>): TavernLobbyRoundResult {
    val matches = mutableMapOf<PlayerId, SimulationState>()
    for (combat in combats) {
        require(combat.step in setOf("MAIN_NEXT", "FINAL_GAMEOVER") && combat.tavernCombatResult() != null) {
            "大厅需要已结算英雄伤害的战果"
        }
        val players = combat.entities.values.filter { it.tags["CARDTYPE"] == "PLAYER" }.map { requireNotNull(it.number("PLAYER_ID")) }
        require(players.size == 2 && players.distinct().size == 2)
        val living = players.filter { it in opponents }
        require(living.isNotEmpty())
        for (id in living) {
            val other = players.first { it != id }
            val ghost = combat.entities.values.any { it.controllerId == other && it.isTavernGhostHero }
            require(combat.player(id)?.number("TURN") == round &&
                    (if (ghost) other !in opponents && opponents[id] == null else opponents[id] == other)) {
                "战果与大厅的本轮配对不符"
            }
            require(matches.put(id, combat) == null) { "玩家在本轮有重复的战果" }
        }
    }
    require(matches.keys == opponents.keys) { "大厅缺少参战玩家的战果" }
    val eliminated = matches.keys.filter { matches.getValue(it).player(it)?.tags?.get("PLAYSTATE") == "LOST" }
    require(standings.toSet() == matches.keys - eliminated.toSet()) { "存活名次与本轮淘汰结果不符" }
    val next = next(standings)
    val winner = standings.singleOrNull()
    val actions = (eliminated + standings).associateWith { id ->
        val combat = matches.getValue(id)
        val result = if (id == winner) {
            val player = requireNotNull(combat.player(id))
            combat.copy(entities = combat.entities + (player.ref to player.copy(tags = player.tags + ("PLAYSTATE" to "WON"))))
        } else combat
        SimulationAction.NextRecruit(result, opponents.size == 2, nextOpponentId = next?.opponents?.get(id))
    }
    return TavernLobbyRoundResult(next, winner, actions)
}
