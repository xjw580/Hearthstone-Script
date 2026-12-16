package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*

/**
 * 圣契骑的减费、增益与攻击策略。
 * @author 肖嘉威
 * @date 2026/11/6 22:57
 */
class LibramPaladinStrategySession : ChoiceStrategySession() {
    private var closed = false
    private var adaptAction: GameAction.PlayCard? = null
    private var adaptVersion: StateVersion? = null

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "策略会话已关闭" }
        return null
    }

    override fun onMulligan(context: DecisionContext, ready: ChoiceView.Preparation.Ready): Decision {
        val hasWeapon = ready.candidates.any { it.cardId == BLADE }
        val hasOpener = ready.candidates.any { it.cardId in OPENERS }
        val kept = mutableSetOf<String>()
        val replace = ready.candidates.filter { card ->
            val keep = card.isCoin || (card.cardId in OPENERS || card.cardId == BLADE ||
                    card.cardId == TECHNICIAN && !hasWeapon ||
                    card.cardId == RESEARCHER && hasOpener) && kept.add(card.cardId)
            !keep
        }.take(ready.maxChoices)
        return if (replace.size < ready.minChoices) Decision.Wait("换牌候选数量不足")
        else context.action(ready.replace(replace))
    }

    override fun onChoice(context: DecisionContext, ready: ChoiceContext): Decision {
        if (ready.minChoices == 0) return Decision.Wait("等待必选候选")
        val version = context.snapshot.version
        val target = adaptAction?.takeIf {
            it.entityId == ready.source?.id &&
                    adaptVersion?.sessionId == version.sessionId && adaptVersion?.epoch == version.epoch
        }?.targetEntityId?.let(context::entity)
        val canAttack = target != null && !target.isFrozen && !target.isCantAttack &&
            (target.turnsInPlay > 0 || target.isCharge || target.cardId == CHAMPION)
        val enemyHealth = context.opponent?.hero?.let { it.health + it.armor } ?: 30
        val ranked = ready.candidates.sortedByDescending { card ->
            when (card.cardId) {
                "UNG_999t7" -> if (target?.isWindfury == true || target?.isMegaWindfury == true) -100 else
                    if (canAttack) 100 + (target?.attack ?: 0) * 8 else 65
                "UNG_999t3" -> if (canAttack && target != null && remainingAttacks(target) > 0 &&
                    (target.attack + 3) * remainingAttacks(target) >= enemyHealth) 500 else if (canAttack) 85 else 35
                "UNG_999t8" -> if (target?.isDivineShield == true) -100 else 70
                "UNG_999t13" -> if (target?.isPoisonous == true) -100 else
                    if (context.opponent?.minions.orEmpty().any { it.health > (target?.attack ?: 3) }) 80 else 25
                "UNG_999t4" -> 45
                "UNG_999t14" -> 50
                "UNG_999t10" -> if (target?.isStealth == true) -100 else 40
                "UNG_999t6" -> if (target?.isTaunt == true) -100 else if ((context.me.hero?.health ?: 30) < 15) 75 else 20
                "UNG_999t2" -> 25
                "UNG_999t5" -> 10
                ATTENDANT, BLADE -> 90
                DIVINITY, WISDOM -> 75 - card.cost * 5
                CLARITY, CRYSTOLOGY, RESEARCHER -> if (context.me.hand.size < 7) 70 else 15
                else -> card.attack * 2 + card.health.coerceAtLeast(0) - card.cost * 3
            }
        }
        return chooseRanked(context, ready, ranked)
    }

    override fun onTurn(context: DecisionContext): Decision {
        val actions = context.actions
        if (actions.all.isEmpty()) return Decision.Wait("等待当前可执行动作")
        val hero = context.me.hero ?: return Decision.Wait("等待英雄状态")
        val opponent = context.opponent ?: return Decision.Wait("等待对手状态")
        val enemyHero = opponent.hero ?: return Decision.Wait("等待对手英雄状态")
        val hand = context.me.hand
        val minions = context.me.minions.filterNot { it.isDormant }
        val enemy = opponent.minions.filterNot { it.isDormant }
        val active = minions.filter { !it.isSilenced }
        val mana = context.me.availableResources
        val slots = ((context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7) - context.me.board.size).coerceAtLeast(0)
        val enemySlots = ((opponent.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7) - opponent.board.size).coerceAtLeast(0)
        val lynessa = active.any { it.cardId == LYNESSA }
        val weapon = context.me.weapon
        val danger = enemy.filterNot { it.isFrozen }.sumOf { it.attack } >= hero.health + hero.armor
        val faceAttackers = actions.attackCandidates.filter { it.target.id == enemyHero.id &&
            (it.attacker.cardType != CardTypeEnum.HERO || it.attacker.isImmuneWhileAttacking || it.attacker.isImmune ||
                it.attacker.isDivineShield || it.attacker.health + it.attacker.armor > enemyHero.attack)
        }.map { it.attacker }.distinctBy { it.id }
        val faceDamage = faceAttackers.sumOf { it.attack * remainingAttacks(it) }
        val canDamageHero = !enemyHero.isImmune && !enemyHero.isDivineShield
        val lethal = canDamageHero && faceDamage >= enemyHero.health + enemyHero.armor
        var best: GameAction? = actions.endTurn
        var bestScore = 0.0
        fun consider(action: GameAction, score: Double) {
            if (score > bestScore) { best = action; bestScore = score }
        }

        for (candidate in actions.attackCandidates) {
            context.cancellation.throwIfCancelled()
            val source = candidate.attacker
            val target = candidate.target
            val dies = !source.isImmune && !source.isImmuneWhileAttacking && !source.isDivineShield &&
                (target.attack >= source.health + source.armor ||
                    target.isPoisonous && target.attack > 0 && source.cardType == CardTypeEnum.MINION)
            val kills = !target.isImmune && !target.isDivineShield &&
                (source.attack >= target.health + target.armor || source.isPoisonous && target.cardType == CardTypeEnum.MINION)
            var score = when {
                target.isImmune || source.cardType == CardTypeEnum.HERO && dies -> -1.0
                target.id == enemyHero.id && (lethal || kills) -> 10000.0 + source.attack
                target.id == enemyHero.id -> 45.0 + source.attack * 3
                else -> {
                    var value = if (kills) 25.0 + target.attack * 4 + target.cost * 2 else 5.0 + source.attack
                    if (target.isTaunt) value += 55
                    if (danger && kills) value += 180
                    if (dies) value -= source.attack * 3 + source.cost * 2 + if (source.cardId in ENGINES) 40 else 0
                    if (dies && source.isDeathrattle && context.snapshot.entities.values.any {
                        it.cardId == "BT_025e" && it.attachedEntityId == source.id
                    } && hand.size <= 8) value += 25
                    value
                }
            }
            if (score > 0) {
                if (source.isLifesteal || source.cardId == CHAMPION && !source.isSilenced)
                    score += minOf(hero.damage, source.attack) * if (danger) 15 else 3
                if (source.id == hero.id && weapon?.cardId == BLADE) {
                    score += 55
                    if (weapon.health == 1 && hand.any { it.cardId in LIBRAMS && it.cost > 0 }) score += 135
                }
            }
            consider(candidate.action, score)
        }

        for (candidate in actions.playCandidates) {
            context.cancellation.throwIfCancelled()
            val card = candidate.card
            val target = candidate.target
            val copies = if (lynessa && card.cost <= 2 && card.cardType == CardTypeEnum.SPELL) 2 else 1
            val spellburstDraw = if (card.cardType == CardTypeEnum.SPELL) active.count {
                it.cardId == RESEARCHER && it.isSpellburst
            } else 0
            val targetDraw = if (target?.cardId == MYRMIDON && !target.isSilenced) copies else 0
            val drawRoom = 11 - hand.size - spellburstDraw - targetDraw
            var score = when (card.cardId) {
                ATTENDANT -> 175.0 + hand.count { it.cardId in LIBRAMS && it.cost > 0 } * 15
                BLADE -> if (weapon != null && actions.attacks.any { it.attackerId == hero.id }) -1.0
                    else if (weapon?.cardId == BLADE && weapon.health > 1) -1.0 else 165.0
                CRYSTOLOGY, CLARITY -> if (drawRoom < 2 * copies) -1.0 else
                    (if (hand.size <= 4) 130.0 else 65.0) + if (card.cardId == CLARITY && card.cost == 0) 25 else 0
                KNIGHT, TECHNICIAN, RESEARCHER -> if (drawRoom < 1) -1.0 else when (card.cardId) {
                    TECHNICIAN -> if (hand.none { it.cardId == BLADE } && weapon?.cardId != BLADE) 125.0 else 30.0
                    RESEARCHER -> 100.0
                    else -> 110.0
                }
                LYNESSA -> if (hand.any { it.cardType == CardTypeEnum.SPELL && it.cost <= 2 && it.cost <= mana - card.cost &&
                    (it.cardId in BUFFS || it.cardId in setOf(CLARITY, CRYSTOLOGY) && hand.size <= 7) }) 240.0 else 60.0
                MYRMIDON -> if (hand.any { it.cardId in BUFFS && it.cost <= mana - card.cost } && hand.size <= 8) 180.0 else 60.0
                CHAMPION -> if (hand.any { it.cardId in BUFFS && it.cost <= mana - card.cost }) 185.0 else
                    if (hero.damage >= 6 || danger) 130.0 else 55.0
                LIGHTRAY -> if (card.cost <= 2) 145.0 else if (danger) 170.0 else 65.0 - card.cost * 3
                WISDOM, DIVINITY -> {
                    if (target == null || target.controllerId != context.playerId || target.cardType != CardTypeEnum.MINION) -1.0
                    else {
                        val gain = (if (card.cardId == WISDOM) 1 else 3) * copies
                        val ready = faceAttackers.any { it.id == target.id }
                        var value = if (card.cost == 0) 130.0 else 55.0 - card.cost * 5
                        if (ready) value += 35 + gain * remainingAttacks(target) * 5
                        if (targetDraw > 0 && drawRoom >= 0) value += 45
                        if (target.isDivineShield) value += 10
                        if (danger && target.isTaunt) value += 65
                        if (target.cardId == CHAMPION && !target.isSilenced || target.isLifesteal)
                            value += minOf(hero.damage, target.attack + gain) * 4
                        if (drawRoom < 0) value = -1.0
                        if (ready && canDamageHero && faceDamage + gain * remainingAttacks(target) >= enemyHero.health + enemyHero.armor)
                            value = 9500.0
                        value
                    }
                }
                ADAPT -> if (target == null || target.controllerId != context.playerId || drawRoom < 0) -1.0 else {
                    val ready = faceAttackers.any { it.id == target.id }
                    if (ready && !target.isWindfury && target.attack >= 3) 200.0 + target.attack * 3
                    else if (targetDraw > 0) 100.0 else if (target.attack >= 5 || target.cardId == CHAMPION) 80.0 else 10.0
                }
                BEAM -> {
                    val damage = (3 + active.sumOf { it.spellPower }) * copies
                    val kills = enemy.count { !it.isImmune && (!it.isDivineShield || copies > 1) &&
                        it.health <= damage - if (it.isDivineShield) damage / copies else 0 }
                    when {
                        canDamageHero && damage >= enemyHero.health + enemyHero.armor -> 10000.0
                        kills > 0 -> 60.0 + kills * 40 + if (danger) 190 else 0
                        enemy.size >= 3 -> 55.0
                        else -> -1.0
                    }
                }
                SHOWDOWN -> {
                    val summoned = minOf(slots, 3 * copies)
                    val enemySummoned = minOf(enemySlots, 3 * copies)
                    val clear = hand.any { it.cardId == BEAM && (it.cost - enemySummoned).coerceAtLeast(0) <= mana - card.cost }
                    when {
                        summoned == 0 -> -1.0
                        clear && summoned >= 2 -> 260.0
                        enemySummoned == 0 -> 100.0 + summoned * 10
                        else -> -1.0
                    }
                }
                REBUKE, DANCE -> if (minions.sumOf { it.attack } >= 8 && !danger) 18.0 else -1.0
                else -> if (card.isCoin) {
                    val extra = copies
                    val follow = hand.any { next -> next.cost in (mana + 1)..(mana + extra) &&
                        next.cardId in setOf(ATTENDANT, BLADE, LYNESSA, MYRMIDON, CHAMPION, RESEARCHER, CRYSTOLOGY) &&
                        (next.cardType != CardTypeEnum.MINION || slots > 0) &&
                        context.snapshot.options.options.any { it.entityId == next.id && it.error == "REQ_ENOUGH_MANA" }
                    }
                    if (follow) 230.0 else -1.0
                } else if (card.cardType == CardTypeEnum.MINION) 35.0 + card.attack + card.health.coerceAtLeast(0) else -1.0
            }
            if (score in 0.0..<9000.0 && spellburstDraw > 0 && drawRoom < 0) score = -1.0
            consider(candidate.action, score)
        }
        for (candidate in actions.powerCandidates) {
            if (candidate.power.id == context.me.heroPower?.id && slots > 0) consider(candidate.action, 2.0)
        }
        val selected = best ?: return Decision.Wait("等待可用动作")
        if (selected is GameAction.PlayCard && context.entity(selected.entityId)?.cardId == ADAPT) {
            adaptAction = selected
            adaptVersion = context.snapshot.version
        }
        return context.action(selected, confirmation = ConfirmationOptions(log = true))
    }

    private fun remainingAttacks(card: EntitySnapshot): Int =
        ((if (card.isMegaWindfury) 4 else if (card.isWindfury) 2 else 1) -
            card.attacksThisTurn).coerceAtLeast(0)

    override fun close() {
        closed = true
        adaptAction = null
        adaptVersion = null
    }

    companion object {
        const val DECK_CODE = "AAEBAYyLBwb30AKd7ALM6wO4xQXWgAbSuQYM2McC2f4C/bgD67kD070E4tMEmY4G9ZUG7d8GkuAGnOgGn+gGAA=="
        private const val ATTENDANT = "BT_020"
        private const val BLADE = "GDB_726"
        private const val WISDOM = "BT_025"
        private const val DIVINITY = "GDB_138"
        private const val CLARITY = "GDB_137"
        private const val CRYSTOLOGY = "BOT_909"
        private const val KNIGHT = "BAR_873"
        private const val TECHNICIAN = "ETC_418"
        private const val RESEARCHER = "GDB_728"
        private const val MYRMIDON = "TID_098"
        private const val LYNESSA = "VAC_507"
        private const val CHAMPION = "ICC_820"
        private const val LIGHTRAY = "TID_077"
        private const val ADAPT = "UNG_961"
        private const val BEAM = "WW_336"
        private const val SHOWDOWN = "WW_051"
        private const val REBUKE = "GIL_203"
        private const val DANCE = "JAM_006"
        private val OPENERS = setOf(ATTENDANT, CRYSTOLOGY, KNIGHT)
        private val LIBRAMS = setOf(WISDOM, DIVINITY, CLARITY)
        private val BUFFS = setOf(WISDOM, DIVINITY, ADAPT)
        private val ENGINES = setOf(LYNESSA, MYRMIDON)
    }
}
