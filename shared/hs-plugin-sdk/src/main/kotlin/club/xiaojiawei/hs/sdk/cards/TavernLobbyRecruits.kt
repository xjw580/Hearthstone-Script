package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.PlayerId

/**
 * 共用酒馆卡池的玩家招募分支
 * @author 肖嘉威
 * @date 2026/12/2 02:34
 */
class TavernLobbyRecruits private constructor(states: Map<PlayerId, SimulationState>) {
    /**
     * 每名玩家最近一次招募状态。各玩家的实体编号只在自己的分支内有效。
     */
    val states = frozenMap(states)

    /**
     * 将从 before 结算完成的招募结果写入新的大厅分支，并同步其他玩家可抽取的库存。
     * before 须取自当前 states。同一份副本被其他玩家取走后，须从新的招募状态重新执行动作。
     * 多人同轮出局时，先写入所有出局玩家的 NextRecruit 结果，再为存活玩家生成下一轮货架。
     */
    fun withRecruit(before: SimulationState, result: ResolutionResult.Completed): TavernLobbyRecruits {
        val after = result.state
        val recruit = requireNotNull(after.recruit)
        val id = recruit.playerId
        require(states[id] === before && before.step != "FINAL_GAMEOVER") { "招募动作需要从该玩家当前的大厅状态结算" }
        val pool = requireNotNull(recruit.pool)
        val inventory = if (after.step == "FINAL_GAMEOVER" && after.player(id)?.tags?.get("PLAYSTATE") == "LOST")
            pool.release(pool.reservations.keys) else pool
        val updated = states.mapValues { (player, state) ->
            if (player == id) {
                if (inventory === pool) after else after.copy(recruit = recruit.copy(pool = inventory))
            } else {
                val other = requireNotNull(state.recruit)
                val otherPool = requireNotNull(other.pool)
                if (otherPool.available == inventory.available) state else
                    state.copy(recruit = other.copy(pool = otherPool.withInventory(inventory.available, otherPool.reservations)))
            }
        }
        return TavernLobbyRecruits(updated)
    }

    companion object {
        /**
         * 将同一时点的二至八名玩家招募状态放入同一大厅。各卡池须已扣除全场占用，
         * 具有相同的空闲库存，并在本玩家的 reservations 中列出其持有及货架上的占用。
         */
        fun from(states: Collection<SimulationState>): TavernLobbyRecruits {
            val players = states.associateBy { requireNotNull(it.recruit).playerId }
            require(players.size == states.size && players.size in 2..8)
            val available = requireNotNull(states.first().recruit?.pool).available
            require(states.all { it.recruit?.pool?.available == available }) { "玩家招募分支的初始公共库存不同" }
            return TavernLobbyRecruits(players)
        }
    }
}
