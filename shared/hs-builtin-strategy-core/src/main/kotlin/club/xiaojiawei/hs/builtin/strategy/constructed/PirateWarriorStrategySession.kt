package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*

/**
 * 海盗战的留牌、火炮铺场与攻击策略。
 * @author 肖嘉威
 * @date 2026/11/6 21:00
 */
class PirateWarriorStrategySession : ChoiceStrategySession() {
    private var closed = false

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "策略会话已关闭" }
        return null
    }

    override fun onMulligan(context: DecisionContext, ready: ChoiceView.Preparation.Ready): Decision {
        val opener = ready.candidates.any { it.cardId in OPENERS }
        val kept = mutableSetOf<String>()
        val replace = ready.candidates.filter { card ->
            val keep = card.isCoin || card.cardId in OPENERS ||
                    opener && card.cardId in setOf(CANNON, PARACHUTE, ENGINEER, HOOK) && kept.add(card.cardId)
            !keep
        }.take(ready.maxChoices)
        return if (replace.size < ready.minChoices) Decision.Wait("换牌候选数量不足")
        else context.action(ready.replace(replace))
    }

    override fun onChoice(context: DecisionContext, ready: ChoiceContext): Decision {
        if (ready.minChoices == 0) return Decision.Wait("等待必选候选")
        val ranked = ready.candidates.sortedByDescending { card ->
            val synergy = when (card.cardId) {
                ENGINEER -> if (context.me.minions.any(::pirate)) 45 else 10
                MONKEY -> if (context.me.minions.count(::pirate) >= 2) 40 else 10
                CROWLEY -> if (context.me.minions.any { it.cardId == GUNNER }) 40 else 5
                DEALER, CANNON -> if (context.me.hand.count(::pirate) >= 2) 35 else 10
                in OPENERS, GUNNER -> 20
                else -> 0
            }
            synergy + card.attack * 2 + card.health.coerceAtLeast(0) - card.cost * 3 +
                    if (card.cost <= context.me.availableResources) 25 else 0
        }
        return chooseRanked(context, ready, ranked)
    }

    override fun onTurn(context: DecisionContext): Decision {
        val actions = context.actions
        if (actions.all.isEmpty()) return Decision.Wait("等待当前可执行动作")
        val minions = context.me.minions
        val enemy = context.opponent?.minions.orEmpty()
        val hand = context.me.hand
        val mana = context.me.availableResources
        val slots = ((context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7) - context.me.board.size).coerceAtLeast(0)
        val active = minions.filter { !it.isSilenced && !it.isDormant }
        val engineers = active.count { it.cardId == ENGINEER }
        val monkeys = active.filter { it.cardId == MONKEY }
        val cannons = active.count { it.cardId == CANNON }
        val gunners = active.count { it.cardId == GUNNER }
        val skippers = active.count { it.cardId == SKIPPER }
        val weapon = context.me.weapon
        val enemyHero = context.opponent?.hero
        val hero = context.me.hero
        val danger = enemy.filterNot { it.isFrozen || it.isDormant }.sumOf { it.attack } >=
            (hero?.health ?: 30) + (hero?.armor ?: 0)
        val faceAttacks = actions.attacks.filter { it.targetId == enemyHero?.id }
        val faceDamage = faceAttacks.distinctBy { it.attackerId }.sumOf {
            attackDamage(context.entity(it.attackerId)!!, engineers, monkeys)
        }
        val lethal = enemyHero != null && !enemyHero.isImmune && !enemyHero.isDivineShield &&
            faceDamage >= enemyHero.health + enemyHero.armor
        val readyPirates = actions.attackers.count(::pirate)
        val warptooth = hand.any { it.cardId == WARPTOOTH } || context.me.deck.any { it.cardId == WARPTOOTH }
        var best: GameAction? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (action in actions.all) {
            context.cancellation.throwIfCancelled()
            val score = when (action) {
                is GameAction.EndTurn -> 0.0
                is GameAction.Attack -> {
                    val source = context.entity(action.attackerId)!!
                    val target = context.entity(action.targetId)!!
                    val damage = attackDamage(source, engineers, monkeys)
                    val health = source.health + source.armor + if (pirate(source)) monkeys.count { it.id != source.id } else 0
                    val dies = !source.isImmune && !source.isImmuneWhileAttacking && !source.isDivineShield &&
                        (target.attack >= health || target.isPoisonous && target.attack > 0 && source.cardType == CardTypeEnum.MINION)
                    val kills = !target.isImmune && !target.isDivineShield &&
                        (damage >= target.health + target.armor || source.isPoisonous && target.cardType == CardTypeEnum.MINION)
                    when {
                        target.isImmune -> -1.0
                        source.cardType == CardTypeEnum.HERO && dies -> -1.0
                        target.id == enemyHero?.id && (lethal || kills) -> 10000.0 + damage
                        target.id == enemyHero?.id -> 35.0 + damage * 3 +
                            if (source.cardType == CardTypeEnum.HERO && weapon?.cardId == HAND_CANNON) gunners * 8 else 0
                        else -> {
                            var value = 8.0 + if (kills) target.attack * 4 + target.cost * 2 + 12 else damage * 2
                            if (target.isTaunt) value += 55
                            if (danger && kills) value += 110
                            if (kills && (target.isAura || target.isTriggerVisual)) value += 15
                            if (dies) value -= source.attack * 3 + source.cost * 2 +
                                if (source.cardId in ENGINES) 35 else 0
                            if (slots == 0 && dies && hand.any { it.cardType == CardTypeEnum.MINION && it.cost <= mana }) value += 35
                            if (source.cardType == CardTypeEnum.HERO && weapon?.cardId == HAND_CANNON) value += gunners * 8
                            value
                        }
                    }
                }
                is GameAction.PlayCard -> {
                    val card = context.entity(action.entityId)!!
                    if (card.isCoin) {
                        val unlocked = hand.filter { next -> next.cost == mana + 1 &&
                            (next.cardType != CardTypeEnum.MINION || slots > 0) &&
                            context.snapshot.options.options.any { it.entityId == next.id && it.error == "REQ_ENOUGH_MANA" } }
                        val chain = hand.filter { it.id != card.id && it.cardType == CardTypeEnum.MINION && it.cost in 1..mana }
                        if (unlocked.any { it.cardId in OPENERS + setOf(CANNON, ENGINEER, MONKEY, HOOK, LAND, CROWLEY, HAND_CANNON) } ||
                            slots >= 2 && chain.any { first -> chain.any { second ->
                                first.id != second.id && first.cost + second.cost == mana + 1 &&
                                    first.cardId in setOf(CANNON, DEALER) && pirate(second)
                            } }) 160.0 else -1.0
                    } else {
                        val followPirate = hand.any { it.id != card.id && pirate(it) && it.cardId != PARACHUTE && it.cost <= mana - card.cost }
                        val summons = when (card.cardId) {
                            HOOK, LAND -> minOf(slots, 2)
                            CROWLEY -> minOf(slots, 3)
                            else -> if (pirate(card)) minOf(slots, 1 + hand.count { it.cardId == PARACHUTE && it.id != card.id }) else 0
                        }
                        var value = when (card.cardId) {
                            CANNON -> if (followPirate && slots >= 2) 125.0 else 58.0
                            DEALER -> if (followPirate && slots >= 2) 115.0 else 65.0
                            ENGINEER -> if (readyPirates > 0 || gunners > 0 || cannons > 0 && followPirate) 135.0 else 62.0
                            MONKEY -> if (readyPirates > 0) 130.0 else 65.0
                            CROWLEY -> 70.0 + minOf((slots - 1).coerceAtLeast(0), 2) * 12 + gunners * 10
                            HOOK -> if (slots > 0) 65.0 + summons * 10 else if (hand.size <= 3) 20.0 else -1.0
                            LAND -> if (hand.size <= 8) 50.0 + summons * 10 else -1.0
                            APPLAUSE -> {
                                val amalgams = minions.count { it.cardId == "NX2_050" || it.cardRace == CardRaceEnum.ALL }
                                val typed = minions.filterNot { it.cardId == "NX2_050" || it.cardRace == CardRaceEnum.ALL }
                                    .map { minion ->
                                        when (minion.cardId) {
                                            PATCHES -> setOf(CardRaceEnum.PIRATE, CardRaceEnum.DEMON)
                                            MONKEY -> setOf(CardRaceEnum.PIRATE, CardRaceEnum.BEAST)
                                            WARPTOOTH -> setOf(CardRaceEnum.BEAST)
                                            else -> setOf(if (pirate(minion)) CardRaceEnum.PIRATE else minion.cardRace)
                                        }.filter { it !in setOf(CardRaceEnum.UNKNOWN, CardRaceEnum.INVALID, CardRaceEnum.BLANK) }
                                    }.filter { it.isNotEmpty() }
                                val draw = 1 + minOf(typed.size, typed.flatten().toSet().size) + amalgams
                                if (hand.size - 1 + draw > 10) -1.0
                                else if (draw == 1 && actions.playableCards.any { it.cardType == CardTypeEnum.MINION }) 10.0
                                else if (hand.size <= 3) 85.0 + draw * 5 else 25.0 + draw * 5
                            }
                            HAND_CANNON -> if (weapon?.cardId == HAND_CANNON && weapon.health > 0) -1.0 else 80.0 + gunners * 10
                            DECKHAND -> if (weapon != null && weapon.health > 0 && weapon.cardId != "OG_058") -1.0 else 60.0
                            PARACHUTE -> if (followPirate && slots >= 2) -1.0 else 40.0
                            PATCHES -> 42.0
                            WARPTOOTH -> if (warptooth && skippers > 0 && minions.count { !it.isImmune && !it.isDivineShield } >= 3 &&
                                hand.any { it.id != card.id && it.cardType == CardTypeEnum.MINION && it.cost <= mana }) 10.0 else 70.0
                            SKIPPER -> {
                                val follow = hand.any { it.id != card.id && it.cardType == CardTypeEnum.MINION && it.cost <= mana - card.cost }
                                val losses = minions.count { it.health <= 1 && !it.isDivineShield && !it.isImmune }
                                when {
                                    follow && slots >= 2 && warptooth && minions.count { !it.isImmune && !it.isDivineShield } >= 2 -> 145.0
                                    follow && enemy.count { it.health == 1 && !it.isDivineShield && !it.isImmune } > losses -> 100.0
                                    losses > 0 -> -1.0
                                    else -> 45.0
                                }
                            }
                            else -> if (card.cardType == CardTypeEnum.MINION) 45.0 + card.attack * 2 + card.health.coerceAtLeast(0) else -1.0
                        }
                        if (value > 0) {
                            value += summons * (cannons * 18 + active.count { it.cardId == DEALER } * 5)
                            if (card.cardType == CardTypeEnum.MINION && skippers > 0) {
                                val pulse = skippers * (1 + engineers + if (card.cardId == ENGINEER) 1 else 0)
                                val ownLoss = minions.filter { !it.isImmune && !it.isDivineShield && it.health <= pulse }
                                    .sumOf { 20 + it.attack * 3 + if (it.cardId in ENGINES) 35 else 0 }
                                val enemyGain = enemy.filter { !it.isImmune && !it.isDivineShield && it.health <= pulse }
                                    .sumOf { 20 + it.attack * 4 }
                                value += enemyGain - ownLoss
                                if (card.health <= pulse && !card.isDivineShield) value -= 35
                                if (warptooth && card.cardId != WARPTOOTH && slots >= 2 &&
                                    minions.count { !it.isImmune && !it.isDivineShield } + (if (card.isDivineShield || card.isImmune) 0 else 1) >= 4) value += 100
                            }
                            if (card.cardType == CardTypeEnum.WEAPON && actions.attacks.any { it.attackerId == hero?.id } && weapon != null) value -= 100
                        }
                        value
                    }
                }
                is GameAction.UsePower -> if (action.entityId == context.me.heroPower?.id) 2.0 else -1.0
                else -> -1.0
            }
            if (score > bestScore) { bestScore = score; best = action }
        }
        val selected = best?.takeIf { bestScore >= 0 } ?: return Decision.Wait("等待可用动作")
        return context.action(selected, confirmation = ConfirmationOptions(log = true))
    }

    private fun pirate(card: EntitySnapshot): Boolean = card.cardRace in setOf(CardRaceEnum.PIRATE, CardRaceEnum.ALL) || card.cardId in PIRATES

    private fun attackDamage(card: EntitySnapshot, engineers: Int, monkeys: List<EntitySnapshot>): Int =
        card.attack + if (pirate(card)) engineers + monkeys.count { it.id != card.id } else 0

    override fun close() { closed = true }

    companion object {
        const val DECK_CODE = "AAEBAQcGkbwC69YHstgHp+AHq+AH8OAHDPsPgrAC6bADpLYDlaoFtNEF/KgGrcUGpuAHqOAHqeAH++AHAA=="
        private const val PATCHES = "CFM_637"
        private const val WARPTOOTH = "JAIL_421"
        private const val CANNON = "GVG_075"
        private const val DECKHAND = "OG_312"
        private const val PARACHUTE = "DRG_056"
        private const val SKIPPER = "YOD_022"
        private const val DEALER = "TOY_518"
        private const val MONKEY = "VAC_938"
        private const val ENGINEER = "CAP_104"
        private const val HOOK = "CAP_105"
        private const val LAND = "CAP_102"
        private const val HAND_CANNON = "CAP_103"
        private const val CROWLEY = "CAP_106"
        private const val GUNNER = "CAP_107t"
        private const val APPLAUSE = "ETC_372"
        private val OPENERS = setOf(DECKHAND, DEALER, "NX2_050", "CORE_DRG_024", "CAP_107")
        private val PIRATES = OPENERS + setOf(PATCHES, PARACHUTE, SKIPPER, MONKEY, ENGINEER, CROWLEY, GUNNER, "DRG_024")
        private val ENGINES = setOf(CANNON, DEALER, MONKEY, ENGINEER, CROWLEY, GUNNER)
    }
}
