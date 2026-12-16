package club.xiaojiawei.hs.simulation.search

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.SimulationOpenResult
import club.xiaojiawei.hs.sdk.cards.SimulationState

/**
 * 搜索只评估独立模拟状态，根动作映射交给模拟会话。
 * @author 肖嘉威
 * @date 2026/10/25
 */
interface SearchModel {
    fun branch(observation: GameSnapshot, seed: Long): SimulationOpenResult
    fun utility(simulated: SimulationState, playerId: Int): Double
}
