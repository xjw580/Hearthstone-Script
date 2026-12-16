package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*
import java.time.Duration

/**
 * 猪猪术的弃牌、亡语复活与野猪循环策略。
 * @author 肖嘉威
 * @date 2026/11/6 15:10
 */
class BoarWarlockStrategySession : ChoiceStrategySession() {
    private var closed = false
    private var previousSnapshot: GameSnapshot? = null
    private val failedActions = mutableSetOf<GameAction>()
    private val discardedMinions = mutableMapOf<Int, String>()
    private val deadIds = mutableSetOf<String>()
    private var pendingDiscard: PendingDiscard? = null

    private class PendingDiscard(
        val decisionId: String,
        val action: GameAction,
        val version: StateVersion,
        val candidates: List<EntitySnapshot>,
        var confirmed: Boolean = false,
    )

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "策略会话已关闭" }
        val previous = previousSnapshot
        if (previous?.version != context.snapshot.version) failedActions.clear()
        if (previous != null && (previous.version.sessionId != context.snapshot.version.sessionId ||
                    previous.version.epoch != context.snapshot.version.epoch)
        ) {
            discardedMinions.clear()
            deadIds.clear()
            pendingDiscard = null
        } else if (previous != null) {
            previous.player(context.playerId).minions.filter { it.isDeathrattle }.forEach { card ->
                val current = context.entity(card.id)
                if (current?.zone == ZoneEnum.GRAVEYARD && card.cardId.isNotEmpty() && current.cardId == card.cardId)
                    deadIds.add(card.cardId)
            }
        }
        pendingDiscard?.takeIf { it.confirmed }?.let { pending ->
            val discarded = pending.candidates.filter { card ->
                val current = context.entity(card.id)
                current?.zone == ZoneEnum.GRAVEYARD && current.cardId == card.cardId
            }
            if (discarded.isNotEmpty()) {
                discarded.filter { it.cardType == CardTypeEnum.MINION }.forEach { discardedMinions[it.id] = it.cardId }
            }
            pendingDiscard = null
        }
        previousSnapshot = context.snapshot
        return null
    }

    override fun onMulligan(context: DecisionContext, ready: ChoiceView.Preparation.Ready): Decision {
        val seen = mutableSetOf<String>()
        val replace = ready.candidates.filter {
            !it.isCoin && (it.cardId !in KEEP || !seen.add(it.cardId))
        }.take(ready.maxChoices)
        return if (replace.size < ready.minChoices) Decision.Wait("换牌候选数量不足")
        else context.action(ready.replace(replace))
    }

    override fun onChoice(context: DecisionContext, ready: ChoiceContext): Decision {
        if (ready.minChoices == 0) return Decision.Wait("等待必选候选")
        val source = ready.source?.cardId
        val hand = context.me.hand
        val pool = discardedMinions.values
        val ranked = ready.candidates.sortedByDescending { card ->
            when (source) {
                DISCARD -> when (card.cardId) {
                    NZOTH -> 1000
                    HAND -> if (hand.size <= 8) 600 else -100
                    FUEL -> if (hand.size <= 9) 500 else -100
                    else -> if (card.cardType == CardTypeEnum.MINION) -1000 else 10
                }

                "BE_017t3" -> if (card.cardId == DINO && pool.isNotEmpty() && pool.all { it == NZOTH }) 1000
                else (if (card.isTaunt) 50 else 0) + card.health.coerceAtLeast(0)

                else -> {
                    val priority = when (card.cardId) {
                        NZOTH -> if (NZOTH !in pool && hand.none { it.cardId == NZOTH }) 900 else 10
                        DINO -> if (hand.none { it.cardId == DINO }) 800 else 20
                        BOAR, SHEEP -> if ((hand + context.me.minions + context.me.inZone(ZoneEnum.GRAVEYARD)).none { it.cardId == card.cardId }) 700 else 30
                        DISCARD -> if (hand.any { it.cardId == NZOTH }) 850 else 200
                        "TTN_463" -> if (hand.any { it.cardId in setOf(NZOTH, HAND, FUEL) }) 600 else 100
                        FUEL, HAND -> 300
                        else -> 100 - card.cost
                    }
                    if (source == "TLC_451" && card.cost > context.me.availableResources) -1000 else priority
                }
            }
        }
        val action = chooseRanked(context, ready, ranked)
        if (action is Decision.Action && source == DISCARD) {
            val selected = (action.action as GameAction.Choose).entityIds.map { context.snapshot.entities.getValue(it) }
            pendingDiscard =
                PendingDiscard(context.decisionId, action.action, context.snapshot.version, selected)
        }
        return action
    }

    override fun onTurn(context: DecisionContext): Decision {
        val actions = context.actions
        if (actions.all.isEmpty()) return Decision.Wait("等待当前可执行动作")
        val me = context.me
        val hero = me.hero ?: return Decision.Wait("等待英雄状态")
        val hand = me.hand
        val minions = me.minions
        val enemy = context.opponent ?: return Decision.Wait("等待对手状态")
        val seeded = discardedMinions.isNotEmpty() && discardedMinions.values.all { it == NZOTH }
        val readyPool = BOAR in deadIds && SHEEP in deadIds && DINO in deadIds && deadIds.size <= 4
        val sword = me.weapon?.cardId == "SW_075t"
        val danger = enemy.minions.sumOf { it.attack } >= hero.health + hero.armor
        val mana = me.availableResources
        val deckSize = me.inZone(ZoneEnum.DECK).size
        val nzothOnBoard = minions.any { it.cardId == NZOTH }
        val dinoOnBoard = minions.any { it.cardId == DINO && !it.isSilenced }
        val comboOnBoard = seeded && nzothOnBoard && dinoOnBoard && minions.any { it.cardId == BOAR }
        val plays = actions.playCandidates
        val drawRoom = 10 - hand.size + 1
        var best: GameAction? = actions.endTurn?.takeUnless { it in failedActions }
        var bestScore = 0.0
        fun consider(action: GameAction, score: Double) {
            if (score > bestScore && action !in failedActions) {
                best = action; bestScore = score
            }
        }
        for (candidate in actions.attackCandidates) {
            val source = candidate.attacker
            val target = candidate.target
            val dies = !source.isDivineShield && !source.isImmune && target.attack >= source.health
            val kills = !target.isDivineShield && !target.isImmune && source.attack >= target.health
            consider(
                candidate.action, when {
                    target.id == enemy.hero?.id && !target.isImmune && source.attack >= target.health + target.armor -> 10000.0
                    source.id == hero.id && sword -> if (target.id == enemy.hero?.id) 3000.0 else 900.0
                    source.id == hero.id -> -1.0
                    comboOnBoard && source.cardId in COMBO -> -1.0
                    dies && source.cardId in setOf(BOAR, SHEEP, TREE) && source.cardId !in deadIds -> 750.0
                    dies && source.cardId == DINO && seeded && !nzothOnBoard -> 950.0
                    kills -> 250.0 + target.attack
                    target.id == enemy.hero?.id -> 20.0 + source.attack
                    else -> -1.0
                }
            )
        }
        for (candidate in actions.powerCandidates) {
            val ability = candidate.action.abilityEntityId?.let(context::entity)?.cardId
            val target = candidate.target
            consider(
                candidate.action, when (ability) {
                    "BE_017t5" -> if (!sword && seeded && readyPool && me.board.size +
                        deadIds.size <= 7 &&
                        minions.none { it.cardId in setOf(BOAR, SHEEP, DINO) }
                    ) 1500.0 else -1.0

                    "BE_017t4" -> if (!sword && comboOnBoard && target?.cardId == SHEEP && target.health <= 4 &&
                        !target.isDivineShield && !target.isImmune && !target.isSilenced &&
                        minions.filter { it.cardId in setOf(BOAR, DINO) }
                            .all { it.health <= 6 && !it.isDivineShield && !it.isImmune }
                    ) 1400.0 else -1.0

                    else -> if (ability == null && candidate.power.cardId in setOf(
                            "CS2_056",
                            "HERO_07bp",
                            "CORE_CS2_056"
                        ) &&
                        !nzothOnBoard && hand.size < 10 && deckSize > 0 && hero.health + hero.armor > 2 +
                        enemy.minions.sumOf { it.attack }
                    ) 80.0 else -1.0
                }
            )
        }
        for (candidate in plays) {
            context.cancellation.throwIfCancelled()
            val card = candidate.card
            val target = candidate.target
            val score = when (card.cardId) {
                BOAR, SHEEP, TREE -> if (card.cardId !in deadIds && minions.none { it.cardId == card.cardId } &&
                    !nzothOnBoard) 500.0 - card.cost else -1.0

                DINO -> if (seeded && !dinoOnBoard && !nzothOnBoard &&
                    (BOAR in deadIds || minions.any { it.cardId == BOAR }) &&
                    (SHEEP in deadIds || minions.any { it.cardId == SHEEP })
                ) 850.0 else -1.0

                NZOTH -> if (seeded && readyPool && !nzothOnBoard && me.board.size <= 3) 1000.0 else -1.0
                DISCARD -> if (!nzothOnBoard && hand.any { it.cardId == NZOTH } && !seeded) 800.0
                else if (!nzothOnBoard && hand.any { it.cardId == HAND } && drawRoom >= 3) 400.0
                else if (!nzothOnBoard && hand.any { it.cardId == FUEL } && drawRoom >= 2) 350.0 else -1.0

                "TTN_463" -> {
                    val highest = hand.filter { it.id != card.id }.let { cards ->
                        val cost = cards.maxOfOrNull { it.cost }
                        cards.filter { it.cost == cost }
                    }
                    if (highest.isEmpty() || highest.any {
                            it.cardId !in setOf(
                                NZOTH,
                                HAND,
                                FUEL
                            )
                        } || comboOnBoard) -1.0
                    else if (highest.all { it.cardId == NZOTH } && !seeded) 820.0
                    else if (highest.all { it.cardType == CardTypeEnum.SPELL } && drawRoom >= 3)
                        if (danger) 900.0 else 380.0 else -1.0
                }

                "CS3_002", "LOOT_017", "BAR_910" -> when {
                    target == null || target.controllerId != context.playerId || target.isImmune -> -1.0
                    comboOnBoard -> -1.0
                    target.cardId == DINO && seeded && !nzothOnBoard -> 1000.0
                    target.cardId in setOf(BOAR, SHEEP, TREE) && target.cardId !in deadIds ->
                        if (card.cardId == "LOOT_017" && hero.health <= 22) 780.0 else 700.0

                    card.cardId == "LOOT_017" && hero.health <= 22 && target.cardId !in COMBO -> if (danger) 950.0 else 200.0
                    card.cardId == "BAR_910" && target.cardId !in COMBO && enemy.minions.any { it.health <= 2 && !it.isDivineShield } -> 400.0
                    else -> -1.0
                }

                "ICC_041" -> if (!comboOnBoard && enemy.minions.any { it.health == 1 && !it.isDivineShield } &&
                    !(dinoOnBoard && !seeded)) if (danger) 950.0 else 300.0 else -1.0

                HAND -> if (!nzothOnBoard && drawRoom >= 3 && deckSize >= 3) 200.0 else -1.0
                FUEL -> if (!nzothOnBoard && drawRoom >= 2 && deckSize >= 2) 220.0 else -1.0
                "TLC_451" -> if (!nzothOnBoard && deckSize > 0 && hand.size < 10) 320.0 else -1.0
                "WW_092" -> if (!nzothOnBoard && deckSize >= 3 && hand.size <= 6) 180.0 else -1.0
                "TSC_908" -> if (!nzothOnBoard && hand.size >= 4 && deckSize >= hand.size - 1 &&
                    hand.none { it.cardId in setOf(NZOTH, DINO, DISCARD) }
                ) 100.0 else -1.0

                "BOT_913" -> if (hand.none { it.cardType == CardTypeEnum.MINION && it.cardId in COMBO } &&
                    enemy.hand.isNotEmpty() && !nzothOnBoard) 40.0 else -1.0

                else -> if (card.isCoin && !nzothOnBoard && hand.any { next ->
                        next.cost == mana + 1 && (next.cardId == DINO && seeded || next.cardId == DISCARD &&
                                hand.any { it.cardId == NZOTH })
                    }) 600.0 else -1.0
            }
            consider(candidate.action, score)
        }
        val selected = best ?: return Decision.Wait("当前没有符合卡组计划的动作")
        if (selected is GameAction.PlayCard && context.entity(selected.entityId)?.cardId == "TTN_463") {
            val candidates = hand.filter { it.id != selected.entityId }
            val highestCost = candidates.maxOf { it.cost }
            pendingDiscard = PendingDiscard(
                context.decisionId, selected, context.snapshot.version,
                candidates.filter { it.cost == highestCost })
        }
        return context.action(
            selected, interaction =
                if (selected is GameAction.UsePower && selected.abilityEntityId != null && selected.targetEntityId != null)
                    InteractionOptions(abilitySelectionDelay = Duration.ZERO) else null
        )
    }

    override fun onActionFeedback(feedback: ActionFeedback) {
        super.onActionFeedback(feedback)
        if (feedback.sourceVersion == previousSnapshot?.version && feedback.observationVersion == feedback.sourceVersion &&
            feedback.status in setOf(ActionFeedback.StatusEnum.REJECTED, ActionFeedback.StatusEnum.UNKNOWN, ActionFeedback.StatusEnum.TIMED_OUT)
        ) failedActions += feedback.action
        val pending = pendingDiscard ?: return
        if (feedback.decisionId != pending.decisionId || feedback.action != pending.action ||
            feedback.sourceVersion != pending.version
        ) return
        when (feedback.status) {
            ActionFeedback.StatusEnum.CONFIRMED -> pending.confirmed = true
            ActionFeedback.StatusEnum.REJECTED, ActionFeedback.StatusEnum.UNKNOWN, ActionFeedback.StatusEnum.TIMED_OUT -> pendingDiscard =
                null

            else -> Unit
        }
    }

    override fun close() {
        closed = true
    }

    companion object {
        const val DECK_CODE = "AAEBAa35AwTX7QPlsATfggeF6wcN/A+NxwLnywL40AKAigO1uQPT+QO4uAXT+gWEngb3owaEmQfWvgcA"
        private const val NZOTH = "BE_017"
        private const val DINO = "UNG_830"
        private const val BOAR = "SW_075"
        private const val SHEEP = "GVG_076"
        private const val TREE = "EDR_485"
        private const val DISCARD = "CATA_490"
        private const val HAND = "BT_300"
        private const val FUEL = "WW_441"
        private val COMBO = setOf(NZOTH, DINO, BOAR, SHEEP)
        private val KEEP = setOf(TREE, BOAR, SHEEP, DISCARD, "TLC_451")
    }
}
