package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.PlayerId
import kotlin.random.Random

/**
 * 单人酒馆八人大厅的逐轮对手安排
 * @author 肖嘉威
 * @date 2026/12/2 02:25
 */
class TavernMatchmaking private constructor(
    private val seats: List<PlayerId>,
    private val previous: List<Map<PlayerId, PlayerId?>>,
    private val nextSeed: Long,
    /**
     * 从一开始计数的招募轮次。
     */
    val round: Int,
    opponents: Map<PlayerId, PlayerId?>,
) {
    /**
     * 本轮每名存活玩家的对手编号。值为 null 表示迎战克尔苏加德的阵容。
     */
    val opponents = frozenMap(opponents)

    /**
     * 本轮常规单人酒馆战斗的英雄伤害上限。进入前四后返回 null。
     */
    val damageCap: Int? get() = when {
        opponents.size <= 4 -> null
        round < 4 -> 5
        round < 8 -> 10
        else -> 15
    }

    /**
     * 按本轮全部战果安排下一轮。standings 为当前存活玩家，按大厅名次从高到低排列。
     * 仅剩一人时对局结束，返回 null。对相同状态和名次重复调用可得到相同配对。
     */
    fun next(standings: List<PlayerId>): TavernMatchmaking? {
        require(standings.isNotEmpty() && standings.distinct().size == standings.size && standings.all { it in opponents })
        if (standings.size == 1) return null
        val nextRound = Math.incrementExact(round)
        val history = (previous + listOf(opponents)).takeLast(3)
        val random = Random(nextSeed)
        val pairs = if (standings.size == seats.size) rotation(seats, nextRound)
        else matchSurvivors(standings, history, random)
        return TavernMatchmaking(seats, history, random.nextLong(), nextRound, pairs)
    }

    companion object {
        /**
         * 为八名不同玩家抽取首轮配对。相同的玩家顺序和 seed 产生相同赛程。
         */
        fun start(players: List<PlayerId>, seed: Long = 0): TavernMatchmaking {
            require(players.size == 8 && players.distinct().size == 8 && players.all { it > 0 })
            val random = Random(seed)
            val seats = players.shuffled(random)
            return TavernMatchmaking(seats, emptyList(), random.nextLong(), 1, rotation(seats, 1))
        }

        private fun rotation(seats: List<PlayerId>, round: Int): Map<PlayerId, PlayerId?> {
            val rotating = seats.drop(1)
            val shift = (round - 1) % rotating.size
            val order = seats.take(1) + rotating.drop(shift) + rotating.take(shift)
            return order.zip(order.asReversed()).toMap()
        }

        private fun matchSurvivors(
            standings: List<PlayerId>, history: List<Map<PlayerId, PlayerId?>>, random: Random,
        ): Map<PlayerId, PlayerId?> {
            val result = mutableListOf<Map<PlayerId, PlayerId?>>()
            val pairs = mutableMapOf<PlayerId, PlayerId?>()
            var fewestRepeats = Int.MAX_VALUE
            var shortestInterval = 0
            fun pair(remaining: List<PlayerId>, repeats: Int, interval: Int) {
                if (repeats > fewestRepeats) return
                if (remaining.isEmpty()) {
                    if (repeats < fewestRepeats || interval > shortestInterval) {
                        result.clear()
                        fewestRepeats = repeats
                        shortestInterval = interval
                    }
                    if (interval == shortestInterval) result.add(pairs.toMap())
                    return
                }
                val first = remaining.first()
                for (other in remaining.drop(1)) {
                    val last = history.indexOfLast { it[first] == other }
                    pairs[first] = other
                    pairs[other] = first
                    pair(remaining.drop(1) - other, repeats + if (last < 0) 0 else 1,
                        if (last < 0) interval else minOf(interval, history.size - last))
                    pairs.remove(other)
                    pairs.remove(first)
                }
            }
            if (standings.size % 2 == 0) pair(standings, 0, Int.MAX_VALUE)
            else {
                val candidates = standings.takeLast(3).filter { id -> history.takeLast(2).none { it[id] == null } }
                for (id in candidates) {
                    pairs[id] = null
                    pair(standings - id, 0, Int.MAX_VALUE)
                    pairs.remove(id)
                }
            }
            return result.random(random)
        }
    }
}
