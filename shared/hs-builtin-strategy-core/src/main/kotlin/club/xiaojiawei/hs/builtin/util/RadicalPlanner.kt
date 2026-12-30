package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

/**
 * 激进策略的手牌组合与战场攻击规划。
 * @author 肖嘉威
 * @date 2026/11/6 20:41
 */
internal object RadicalPlanner {
    data class HandPlan(val score: Double = 0.0, val cards: List<EntitySnapshot> = emptyList())

    fun hand(
        cards: List<EntitySnapshot>,
        mana: Int,
        slots: Int,
        settings: RadicalSettings,
        magnetic: Set<EntityId> = emptySet(),
        alternativeCost: Set<EntityId> = emptySet(),
    ): HandPlan {
        val plans = linkedMapOf((0 to 0) to HandPlan())
        for (card in cards.filterNot { it.isCoin }) {
            // alternativeCost 中的牌已由客户端授权以残骸、生命等替代资源支付，不占法力预算。
            val manaCost = if (card.id in alternativeCost) 0 else card.cost
            val space = if (card.id !in magnetic && card.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION)) 1 else 0
            for ((used, plan) in plans.toList()) {
                val next = used.first + manaCost to used.second + space
                if (next.first > mana || next.second > slots) continue
                val score = plan.score + manaCost + settings.weight(card)
                if (score > (plans[next]?.score ?: Double.NEGATIVE_INFINITY))
                    plans[next] = HandPlan(score, plan.cards + card)
            }
        }
        val best = plans.values.maxWithOrNull(compareBy<HandPlan> { it.score }.thenBy { -it.cards.sumOf(EntitySnapshot::cost) })
            ?: HandPlan()
        return best.copy(cards = best.cards.sortedByDescending(settings::powerWeight))
    }

    private class Fighter(
        val card: EntitySnapshot,
        private val value: Double,
        attackValue: Double,
        var attacks: Int,
    ) {
        val hero = card.cardType == CardTypeEnum.HERO
        val taunt = card.isTaunt
        val targetable = !card.isImmune && !card.isStealth && !card.isDormant && !card.isUntouchable
        val damage = card.attack
        val poisonous = card.isPoisonous
        val immune = card.isImmune
        val immuneWhileAttacking = card.isImmuneWhileAttacking
        private val attackScore = attackValue * damage
        var health = card.health + card.armor
        var shield = card.isDivineShield
        var score = calculateScore()
        lateinit var targets: List<Fighter>
        lateinit var equivalents: List<Fighter>

        fun equivalentTo(other: Fighter): Boolean =
            hero == other.hero && value == other.value && attackScore == other.attackScore &&
                    damage == other.damage && poisonous == other.poisonous && immune == other.immune &&
                    immuneWhileAttacking == other.immuneWhileAttacking && taunt == other.taunt &&
                    targetable == other.targetable && card.controllerId == other.card.controllerId && targets == other.targets

        fun state(includeAttacks: Boolean): Long {
            if (health <= 0) return 0
            val remaining = if (includeAttacks) attacks else 0
            return (remaining.toLong() shl 32) or (health.toLong() shl 1) or if (shield) 1L else 0L
        }

        fun duplicate() = equivalents.any { it.health == health && it.shield == shield && it.attacks == attacks }

        private fun calculateScore(): Double = if (health <= 0) 0.0 else
            (health + attackScore) * value + (if (hero) 1_000_000 else 0) + (if (shield) damage * 0.3 else 0.0)

        private inline fun <T> hitBy(source: Fighter, visit: () -> T): T {
            if (source.damage <= 0 || immune) return visit()
            val previousHealth = health
            val previousShield = shield
            val previousScore = score
            if (shield) shield = false
            else if (source.poisonous && !hero) health = 0
            else health -= source.damage
            score = calculateScore()
            val result = visit()
            health = previousHealth
            shield = previousShield
            score = previousScore
            return result
        }

        inline fun <T> attack(target: Fighter, visit: () -> T): T {
            attacks--
            val result = target.hitBy(this) {
                if (immuneWhileAttacking) visit() else hitBy(target, visit)
            }
            attacks++
            return result
        }
    }

    fun attack(
        context: DecisionContext,
        settings: RadicalSettings,
        roots: List<GameAction.Attack>
    ): GameAction.Attack? {
        if (roots.isEmpty()) return null
        fun fighters(player: PlayerView, active: Boolean): Array<Fighter> =
            (player.minions + listOfNotNull(player.hero)).map { card ->
                var weight = settings.weight(card)
                if (card.isDeathrattle) weight -= 0.3
                if (card.isTaunt) weight += 0.1
                if (card.isAdjacentBuff) weight += 0.3
                if (card.isAura) weight += 0.3
                if (card.isWindfury) weight += 0.15
                if (card.isMegaWindfury) weight += 0.4
                if (card.isTitan) weight += 0.5
                if (card.isTriggerVisual) weight += 0.1
                if (card.isPoisonous) weight += 0.1
                weight += card.spellPower * 0.1
                if (card.cardType == CardTypeEnum.HERO) weight += 0.01
                if (active && card.cardId.contains("NEW1_021")) weight = 15.0
                var attackWeight = 1.2
                if (card.isLifesteal) attackWeight += 0.1
                if (card.isReborn) attackWeight -= max((5 - card.attack) / 10.0, 0.1)
                val available = if (active) roots.any { it.attackerId == card.id }
                else card.attack > 0 && !card.isDormant && !card.isFrozen && !card.isCantAttack
                val count = if (!available) 0 else
                    ((if (card.isMegaWindfury) 4 else if (card.isWindfury) 2 else 1) -
                            if (active) card.attacksThisTurn else 0).coerceAtLeast(0)
                Fighter(card, weight, attackWeight, count)
            }.toTypedArray()

        val enemy = context.opponent ?: return null
        val mine = fighters(context.me, true)
        val theirs = fighters(enemy, false)
        val limit = min(12, Runtime.getRuntime().availableProcessors())
        val inversion = mine.sumOf { it.attacks } + theirs.size <= limit &&
                theirs.sumOf { it.attacks } + mine.size <= limit
        return AttackSearch(context, mine, theirs, settings, inversion).choose(roots.toHashSet())
    }

    private class AttackSearch(
        private val context: DecisionContext,
        mine: Array<Fighter>,
        theirs: Array<Fighter>,
        settings: RadicalSettings,
        inversion: Boolean,
    ) {
        private val start = System.nanoTime()
        private val moves: Board
        private val replies: Board?
        private var width = 1
        private var narrowed = false

        init {
            prepareTargets(mine, theirs, settings, true)
            prepareTargets(theirs, mine, settings, false)
            moves = Board(mine, theirs, false)
            replies = if (inversion) Board(theirs, mine, true) else null
        }

        private fun prepareTargets(
            own: Array<Fighter>,
            other: Array<Fighter>,
            settings: RadicalSettings,
            active: Boolean
        ) {
            for ((index, fighter) in own.withIndex()) {
                val card = fighter.card
                val preference = settings.find(card.cardId)?.power?.firstOrNull()
                val rush = active && (card.isAttackableByRush || card.isRush && card.turnsInPlay == 0)
                fighter.targets = other.filter { target ->
                    target.targetable && !(rush && target.hero) && (preference == null ||
                            RadicalTargets.matches(
                                preference,
                                target.card,
                                card.controllerId,
                                RadicalSettings.EffectEnum.UNKNOWN,
                                true
                            ))
                }
                fighter.equivalents = own.take(index).filter(fighter::equivalentTo)
            }
        }

        private fun expired(): Boolean {
            context.cancellation.throwIfCancelled()
            return System.nanoTime() - start >= SEARCH_NANOS ||
                    context.deadline != Instant.MAX && !Instant.now().isBefore(context.deadline)
        }

        fun choose(legal: Set<GameAction.Attack>): GameAction.Attack? {
            if (expired() || moves.defeated()) return null
            val roots = moves.available(roots = true).filter { it.action() in legal }
            if (roots.isEmpty()) return null

            // 每轮遍历全部合法首步，只扩宽后续攻防。不同宽度的分数不能混用。
            var selected: GameAction.Attack? = null
            do {
                narrowed = false
                moves.clear()
                replies?.clear()
                val baseline = evaluate(Double.NEGATIVE_INFINITY) ?: break
                var best = Double.NEGATIVE_INFINITY
                var choice: Strike? = null
                for (root in roots) {
                    val result = root.simulate { search(moves) } ?: return selected
                    if (result > best) {
                        best = result
                        choice = root
                    }
                }
                selected = choice?.takeIf { best >= baseline }?.action()
                width *= 2
            } while (narrowed && !expired())
            return selected
        }

        private fun combined(current: Double, reply: Double) = 0.6 * current - 0.4 * reply

        // 对手可以放弃攻击，已找到的任一反击都给出了当前停手分数的上界。
        private fun evaluate(best: Double): Double? {
            val current = moves.value()
            if (replies == null || moves.defeated()) return max(best, current)
            val reply = search(replies, current, best) ?: return null
            return max(best, combined(current, reply))
        }

        private fun search(board: Board, current: Double = 0.0, cutoff: Double = Double.NEGATIVE_INFINITY): Double? {
            if (expired()) return null
            val position = board.position()
            board.cached(position)?.let { return it }
            var best = if (board.reverse) board.value() else Double.NEGATIVE_INFINITY
            if (!board.defeated()) {
                if (board.reverse && combined(current, best) <= cutoff) return best
                val strikes = board.available()
                if (strikes.size > width) {
                    narrowed = true
                    for (strike in strikes) strike.priority = strike.simulate { board.value() }
                    strikes.sortByDescending { it.priority }
                }
                for (i in 0 until min(width, strikes.size)) {
                    val score = strikes[i].simulate { search(board, current, cutoff) } ?: return null
                    best = max(best, score)
                    if (board.reverse && combined(current, best) <= cutoff) return best
                }
            }
            if (!board.reverse) best = evaluate(best) ?: return null
            board.remember(position, best)
            return best
        }
    }

    private data class Strike(val attacker: Fighter, val target: Fighter) {
        var priority = 0.0
        fun action() = GameAction.Attack(attacker.card, target.card)
        inline fun <T> simulate(visit: () -> T) = attacker.attack(target, visit)
    }

    private class Board(private val own: Array<Fighter>, private val other: Array<Fighter>, val reverse: Boolean) {
        private val heroes = (own + other).filter { it.hero }
        private val taunts = other.filter { it.taunt && it.targetable }
        private val strikes = own.flatMap { attacker -> attacker.targets.map { Strike(attacker, it) } }
        private val groups = groups(own) + groups(other)
        private val table = arrayOfNulls<Position>(1 shl min(16, 2 * own.sumOf { it.attacks } + other.size))

        fun defeated() = heroes.any { it.health <= 0 }

        fun value(): Double = own.sumOf { it.score } - other.sumOf { it.score } -
                if (taunts.any { it.health > 0 }) 2_000_000.0 else 0.0

        fun available(roots: Boolean = false): MutableList<Strike> {
            val forced = taunts.any { it.health > 0 }
            return strikes.filterTo(ArrayList()) { (attacker, target) ->
                attacker.health > 0 && attacker.attacks > 0 && target.health > 0 && (!forced || target.taunt) &&
                        (roots || !attacker.duplicate() && !target.duplicate())
            }
        }

        private fun groups(side: Array<Fighter>) = side.groupBy { it.equivalents.firstOrNull() ?: it }.values.toList()

        // 只在行为及权重相同的角色组内排序，反击时我方剩余攻击次数不再影响结果。
        fun position(): Position {
            val state = LongArray(own.size + other.size)
            var index = 0
            for (group in groups) {
                val start = index
                for (fighter in group) {
                    state[index] = fighter.state(!reverse || index < own.size)
                    index++
                }
                if (group.size > 1) state.sort(start, index)
            }
            return Position(state, table.size)
        }

        class Position(val state: LongArray, size: Int) {
            val index = state.fold(1) { hash, code ->
                31 * hash + (code ushr 32).toInt() * 37 + code.toInt()
            }.let { (it xor (it ushr 16)) and (size - 1) }
            var score = 0.0
        }

        fun clear() = table.fill(null)

        fun cached(position: Position): Double? =
            table[position.index]?.takeIf { it.state.contentEquals(position.state) }?.score

        fun remember(position: Position, score: Double) {
            position.score = score
            table[position.index] = position
        }
    }

    private const val SEARCH_NANOS = 500_000_000L
}
