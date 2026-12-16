package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.PlayerId

/**
 * 一场酒馆自动战斗的胜者和幸存阵容。
 * @author 肖嘉威
 * @date 2026/12/2 01:15
 */
class TavernCombatResult internal constructor(survivors: List<SimEntity>) {
    /**
     * 双方场上幸存的战斗随从，保留其控制者、站位及酒馆等级 TECH_LEVEL。
     */
    val survivors = frozenList(survivors)

    /**
     * 仅一方仍有随从时返回其玩家编号，平局返回 null。
     */
    val winnerId: PlayerId? = survivors.map { it.controllerId }.distinct().singleOrNull()
}

/**
 * 读取已结束的酒馆战斗分支的结果。英雄承伤后的触发不会改变战斗结束时的幸存阵容。
 * 其他阶段或招募状态返回 null。
 */
fun SimulationState.tavernCombatResult(): TavernCombatResult? {
    if (recruit != null || entities.values.none {
            it.tags["CARDTYPE"] == "GAME" && it.tags["BACON_IN_COMBAT_PHASE"] == "1"
        }) return null
    if (step == "MAIN_NEXT" || step == "FINAL_GAMEOVER") return settledCombat
    if (step != "MAIN_CLEANUP") return null
    val survivors = entities.values.filter {
        it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" && (it.number("DORMANT") ?: 0) == 0
    }.sortedWith(compareBy({ it.controllerId }, { it.position }))
    return TavernCombatResult(survivors)
}
