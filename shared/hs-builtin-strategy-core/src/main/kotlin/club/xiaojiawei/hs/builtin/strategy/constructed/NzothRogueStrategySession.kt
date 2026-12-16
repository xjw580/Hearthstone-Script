package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*
import java.time.Duration

/**
 * 恩佐斯猪贼的留牌、过牌和亡语循环策略。
 * @author 肖嘉威
 * @date 2026/10/31 12:22
 */
class NzothRogueStrategySession : ChoiceStrategySession() {
    private var closed = false
    private val boarEntities = mutableSetOf<Int>()
    private var swordAttackWeaponId: Int? = null
    private var swordAttackTurn: Int? = null
    private var swordAttackCount = 0

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "策略会话已关闭" }
        val own = context.snapshot.entities.values.filter { it.controllerId == context.playerId }
        boarEntities += own.filter { it.cardId == BOAR }.map { it.id }
        boarEntities += context.observation.history.plays.filter { it.playerId == context.playerId && it.cardId == BOAR }
            .map { it.entityId }
        return null
    }

    override fun onMulligan(context: DecisionContext, selection: ChoiceView.Preparation.Ready): Decision {
        val replace = selection.candidates.filter { card ->
            !card.isCoin && card.cardId.isNotEmpty() && card.cardType != CardTypeEnum.MINION && card.cardId !in KEEP
        }.take(selection.maxChoices)
        return if (replace.size >= selection.minChoices) context.action(selection.replace(replace))
        else Decision.Wait("换牌候选数量不足")
    }

    override fun onChoice(context: DecisionContext, selection: ChoiceContext): Decision {
        if (selection.minChoices == 0) return Decision.Wait("等待必选候选")
        val owned = context.me.hand + context.me.minions + context.me.inZone(ZoneEnum.GRAVEYARD)
        val summon = selection.source?.cardId in setOf(NZOTH, "BE_017t3")
        val ranked = selection.candidates.sortedByDescending { card ->
            if (summon) (if (card.isTaunt) 50 else 0) + card.attack * 2 + card.health.coerceAtLeast(0)
            else when {
                card.cardId in COMBO && owned.none { it.cardId == card.cardId } -> 100
                card.cardId in DRAW -> 60
                card.cardId in setOf("LOOT_214", "REV_939") -> 40
                card.isCoin || card.cardId == "CFM_630" -> 30
                else -> 10 - card.cost
            }
        }
        return chooseRanked(context, selection, ranked)
    }

    override fun onTurn(context: DecisionContext): Decision {
        val own = context.snapshot.entities.values.filter { it.controllerId == context.playerId }
        val actions = context.legalActions
        if (actions.isEmpty()) return Decision.Wait("等待当前可执行动作")
        val hand = context.me.hand
        val minions = context.me.minions
        val handMinions = hand.filter { it.cardType == CardTypeEnum.MINION }
        if (handMinions.any { card -> card.cardId in COMBO && context.snapshot.options.options.any {
            it.entityId == card.id && it.error == "REQ_NOT_MINION_JUST_PLAYED"
        } }) return Decision.Wait("等待连招随从入场与战吼状态更新")
        val deck = context.me.inZone(ZoneEnum.DECK)
        val revealedOutsideDeck = own.filter { it.zone != ZoneEnum.DECK }.map { it.cardId }.filter(String::isNotEmpty).toSet() +
            context.observation.history.plays.filter { it.playerId == context.playerId }.mapNotNull { it.cardId }
        val remainingMinions = deck.count { it.cardType == CardTypeEnum.MINION || it.cardId in COMBO } +
            minOf(deck.count { it.cardId.isBlank() && it.cardType in setOf(CardTypeEnum.UNKNOWN, CardTypeEnum.INVALID) },
                COMBO.count { id -> id !in revealedOutsideDeck && deck.none { it.cardId == id } })
        val graveyard = context.me.inZone(ZoneEnum.GRAVEYARD)
        val dead = graveyard.map { it.cardId }.filter(String::isNotEmpty).toSet()
        val mana = context.me.availableResources
        val enemyHero = context.opponent?.hero
        val health = context.me.hero?.health ?: 30
        val enemyDamage = context.opponent?.minions?.sumOf { it.attack } ?: 0
        val danger = enemyDamage >= health + (context.me.hero?.armor ?: 0)
        val armed = own.any { it.cardId == "TID_078e" && it.zone == ZoneEnum.PLAY }
        val illusionist = handMinions.firstOrNull { it.cardId == ILLUSIONIST }
        val shambler = handMinions.firstOrNull { it.cardId == SHAMBLER }
        val fuel = handMinions.isNotEmpty() && handMinions.all { it.cardId == NZOTH }
        val lostBoar = boarEntities.any { context.entity(it)?.cardId?.let { id -> id.isNotEmpty() && id != BOAR } == true } &&
            own.none { it.cardId == BOAR && it.zone in setOf(ZoneEnum.HAND, ZoneEnum.DECK, ZoneEnum.PLAY, ZoneEnum.GRAVEYARD) }
        val reviveCount = (dead + ILLUSIONIST).count { it in setOf(BOAR, TENTACLE, ILLUSIONIST) }
        val startAction = startAction(context, own, dead, lostBoar)
        val starting = startAction != null
        val spikeDiscount = own.any { it.cardId in SPIKE_ENCHANTMENTS && it.zone == ZoneEnum.PLAY }
        val finishers = hand.filter { it.cardId in REMOVAL }
        val reservedFinisher = finishers.singleOrNull()?.takeIf {
            !armed && shambler == null && handMinions.any { it.cardId == NZOTH } &&
                (illusionist != null || minions.any { it.cardId == ILLUSIONIST })
        }?.id
        val looping = fuel && minions.any { it.cardId == NZOTH && it.health <= 3 } &&
            minions.any { it.cardId == ILLUSIONIST && it.health == 3 && !it.isDivineShield }
        val preserveHeroAttack = !lostBoar && (starting || looping || minions.any { it.cardId == NZOTH })
        val weapon = context.me.weapon
        val sword = weapon?.cardId == "SW_075t"
        if (context.snapshot.turn != swordAttackTurn || weapon?.id != swordAttackWeaponId) swordAttackWeaponId = null
        val heroAttackCount = context.me.hero?.attacksThisTurn ?: 0
        val swordAttackObserved = swordAttackWeaponId != null && heroAttackCount > swordAttackCount
        if (sword && !swordAttackObserved && weapon!!.health == 3 && actions.none {
            it is GameAction.Attack && it.attackerId == context.me.hero?.id
        }) {
            actions.firstOrNull { it is GameAction.EndTurn }?.let { return context.action(it) }
        }
        val comboPlayed = context.me.cardsPlayedThisTurn > 0
        var best: GameAction? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (action in actions) {
            context.cancellation.throwIfCancelled()
            val score = when (action) {
                is GameAction.Trade -> if (!starting && !looping && action.entityId != reservedFinisher && own.any { it.zone == ZoneEnum.DECK } && mana > 0)
                    if (context.entity(action.entityId)?.cardId == "DED_004") 60.0 else 25.0 else -1.0
                is GameAction.EndTurn -> 0.0
                is GameAction.UsePower -> {
                    val ability = action.abilityEntityId?.let { context.entity(it)?.cardId }
                    val target = action.targetEntityId?.let(context::entity)
                    when (ability) {
                        "BE_017t5" -> if (context.me.board.size < 7 &&
                            (lostBoar || context.me.board.size + reviveCount <= 7) &&
                            dead.any { it in setOf(BOAR, TENTACLE, ILLUSIONIST) }) 1050.0 else -1.0
                        "BE_017t4" -> when {
                            looping && target?.cardId == TENTACLE && target.health == 1 && !target.isDivineShield -> 1000.0
                            lostBoar && target?.cardId != TENTACLE && target?.isDeathrattle == true -> 400.0
                            else -> -1.0
                        }
                        "BE_017t3" -> if (lostBoar && context.me.board.size < 7) 550.0 else -1.0
                        "BE_017t6" -> if (lostBoar && target != null) 300.0 - target.health.coerceAtLeast(0) else -1.0
                        else -> if (action.abilityEntityId == null && context.me.weapon == null && !starting && !looping) 5.0 else -1.0
                    }
                }
                is GameAction.Attack -> {
                    val source = context.entity(action.attackerId) ?: continue
                    val target = context.entity(action.targetId) ?: continue
                    val attack = source.attack
                    val killsMinion = target.cardType == CardTypeEnum.MINION && !target.isImmune &&
                        !target.isDivineShield && attack >= target.health
                    val lethal = target.cardType == CardTypeEnum.HERO && !target.isImmune && attack >= target.health.toLong() + target.armor
                    when {
                        lethal -> 10000.0
                        source.cardType == CardTypeEnum.HERO && sword -> if (target.id == enemyHero?.id) 2000.0 else 100.0
                        source.cardType == CardTypeEnum.HERO && preserveHeroAttack -> -1.0
                        source.cardId in setOf(BOAR, TENTACLE, ILLUSIONIST) && fuel && minions.any { it.cardId == NZOTH } -> -1.0
                        source.cardId == ILLUSIONIST && !fuel -> -1.0
                        source.cardId in setOf(BOAR, TENTACLE) && source.cardId !in dead && target.cardType == CardTypeEnum.MINION &&
                            !source.isDivineShield && target.attack >= source.health ->
                            925.0 + (if (killsMinion) 40.0 else 0.0) + removalValue(target)
                        source.cardType == CardTypeEnum.HERO && target.cardType == CardTypeEnum.MINION &&
                            target.attack >= health + source.armor -> -1.0
                        killsMinion ->
                            (if (sword && target.isTaunt) 1020.0
                            else if (source.cardType == CardTypeEnum.HERO && context.me.weapon?.cardId == "DEEP_014") 880.0
                            else 820.0) + removalValue(target)
                        target.cardType == CardTypeEnum.MINION && source.cardType == CardTypeEnum.MINION -> 300.0 + target.attack * 2
                        target.id == enemyHero?.id && source.cardType == CardTypeEnum.MINION && actions.any {
                            it is GameAction.Attack && it.attackerId == source.id && context.entity(it.targetId)?.cardType == CardTypeEnum.MINION
                        } -> -1.0
                        target.id == enemyHero?.id -> 20.0 + attack
                        target.isTaunt -> 70.0
                        else -> -1.0
                    }
                }
                is GameAction.PlayCard -> {
                    val card = context.entity(action.entityId) ?: continue
                    val target = action.targetEntityId?.let(context::entity)
                    val cost = card.cost
                    when {
                        action == startAction -> 900.0
                        card.cardId in setOf(ILLUSIONIST, SHAMBLER) -> -1.0
                        card.cardId == NZOTH -> if (minions.none { it.cardId == NZOTH } &&
                            own.none { it.cardId == ILLUSIONIST && it.zone in setOf(ZoneEnum.HAND, ZoneEnum.PLAY, ZoneEnum.GRAVEYARD) }) 500.0 else -1.0
                        card.cardId in setOf(BOAR, TENTACLE) -> if (card.cardId !in dead) 700.0 else -1.0
                        card.isCoin || card.cardId == "CFM_630" -> {
                            val enablesDraw = !starting && !looping && !sword && !spikeDiscount && hand.any { next ->
                                next.cardId in DRAW && (next.cost > mana ||
                                    !comboPlayed && next.cardId in setOf("DMF_515", "TSC_916")) &&
                                    context.snapshot.options.options.any { option ->
                                        option.entityId == next.id && option.type == "POWER" &&
                                            option.error in setOf("NONE", "REQ_ENOUGH_MANA") &&
                                            option.subOptions.isEmpty() && option.targets.isEmpty()
                                    } && (sequenceCost(listOf(action, GameAction.PlayCard(next.id, null, null)), context, own)
                                        ?: Int.MAX_VALUE) <= mana
                            }
                            if (enablesDraw) 250.0 else -1.0
                        }
                        card.cardId in setOf("CORE_EX1_145", "EX1_145") -> if (hand.any {
                            it.cardId in DRAW && it.cost >= 2 && it.cost - 2 <= mana
                        } && hand.size <= 9 && !starting && !armed && !spikeDiscount && own.none { it.cardId == "EX1_145o" && it.zone == ZoneEnum.PLAY }) 240.0 else -1.0
                        card.cardId in REMOVAL -> when {
                            target == null || target.isImmune -> -1.0
                            target.controllerId != context.playerId && target.cardType == CardTypeEnum.HERO &&
                                target.health + target.armor <= 3 -> 10000.0
                            action.entityId == reservedFinisher && !danger && !sword -> -1.0
                            target.controllerId == context.playerId && (looping || minions.any { it.cardId == NZOTH }) -> -1.0
                            target.cardType == CardTypeEnum.MINION && canKill(card, target) -> {
                                val followup = card.cardId == "REV_939" && hand.any {
                                    it.id != card.id && (it.cardId in DRAW || it.cardId in setOf(BOAR, TENTACLE)) &&
                                        (it.cardId !in setOf("DMF_515", "WC_016") || hand.size <= 9) &&
                                        (sequenceCost(listOf(action, GameAction.PlayCard(it.id, null, null)), context, own) ?: Int.MAX_VALUE) <= mana
                                }
                                when {
                                    target.controllerId != context.playerId -> (if (danger || sword && target.isTaunt) 880.0 else 280.0) +
                                        removalValue(target) + if (followup) 180.0 else 0.0
                                    target.cardId in setOf(BOAR, TENTACLE) && target.cardId !in dead && !armed && followup -> 460.0
                                    else -> -1.0
                                }
                            }
                            else -> -1.0
                        }
                        card.cardId == "LOOT_214" -> if (danger) 880.0 else if (health <= 15 || enemyDamage >= 6) 170.0 else -1.0
                        card.cardId == "REV_825" -> if (hand.size <= 7 && !starting) 40.0 else -1.0
                        card.cardId == "DEEP_014" -> if (context.me.weapon == null && !sword && !preserveHeroAttack && hand.size <= 9) 200.0 else -1.0
                        card.cardId == "DED_004" -> if (context.me.weapon == null && !preserveHeroAttack) 30.0 else -1.0
                        card.cardId in DRAW -> when {
                            starting || looping -> -1.0
                            card.cardId == "WC_016" && hand.size - 1 + minOf(2, remainingMinions) > 10 -> -1.0
                            card.cardId == "DMF_515" && (!comboPlayed || hand.size > 9) -> -1.0
                            card.cardId == "TSC_916" && !comboPlayed -> -1.0
                            card.cardId == "WC_016" && remainingMinions >= 2 -> 800.0 - cost
                            card.cardId == "TOY_510" && handMinions.any { it.cardId == NZOTH } &&
                                handMinions.any { it.cardId == ILLUSIONIST } && handMinions.any { it.cardId == SHAMBLER } -> 10.0
                            else -> (if (spikeDiscount && card.cardId in setOf("WC_016", "DMF_515", "TLC_515")) 780.0 else 220.0) - cost
                        }
                        else -> -1.0
                    }
                }
                else -> -1.0
            }
            if (score > bestScore) { best = action; bestScore = score }
        }
        val selected = best?.takeIf { bestScore >= 0 } ?: return Decision.Wait("当前没有符合卡组计划的动作")
        if (selected is GameAction.Attack && selected.attackerId == context.me.hero?.id && sword) {
            swordAttackWeaponId = weapon!!.id
            swordAttackTurn = context.snapshot.turn
            swordAttackCount = heroAttackCount
        }
        return context.action(selected, interaction =
            if (selected is GameAction.UsePower && selected.abilityEntityId != null && selected.targetEntityId != null)
                InteractionOptions(abilitySelectionDelay = Duration.ZERO)
            else null)
    }

    /**
     * 比较能在本回合拉出恩佐斯的短出牌序列；每次只执行当前仍合法的第一步。
     */
    private fun startAction(context: DecisionContext, own: List<EntitySnapshot>, dead: Set<String>, lostBoar: Boolean): GameAction? {
        val hand = context.me.hand
        val minions = context.me.minions
        val actions = context.legalActions
        val handMinions = hand.filter { it.cardType == CardTypeEnum.MINION }
        if (minions.any { it.cardId == NZOTH } || handMinions.none { it.cardId == NZOTH } ||
            handMinions.any { it.cardId !in setOf(NZOTH, ILLUSIONIST, SHAMBLER) }) return null
        if (TENTACLE !in dead && minions.none { it.cardId == TENTACLE } ||
            !lostBoar && BOAR !in dead && minions.none { it.cardId == BOAR }) return null
        val illusionist = handMinions.firstOrNull { it.cardId == ILLUSIONIST }
            ?: minions.firstOrNull { it.cardId == ILLUSIONIST } ?: return null
        if (illusionist.isSilenced) return null
        val shambler = handMinions.firstOrNull { it.cardId == SHAMBLER }
        if (illusionist.zone == ZoneEnum.PLAY && handMinions.any { it.cardId != NZOTH }) return null
        val reviveCount = (dead + ILLUSIONIST).count { it in setOf(BOAR, TENTACLE, ILLUSIONIST) }
        val boardAfterPull = context.me.board.size + (if (shambler != null) 1 else 0) +
            (if (illusionist.zone == ZoneEnum.HAND) 1 else 0)
        if (boardAfterPull + reviveCount > 7) return null
        val armed = own.any { it.cardId == "TID_078e" && it.zone == ZoneEnum.PLAY }
        val sequences = mutableListOf<List<GameAction.PlayCard>>()
        val playIllusionist = listOf(GameAction.PlayCard(illusionist.id, null, null)).takeIf { illusionist.zone == ZoneEnum.HAND }.orEmpty()
        if (illusionist.zone == ZoneEnum.HAND && (armed || shambler != null)) {
            sequences += (shambler?.let { listOf(GameAction.PlayCard(it.id, null, null)) }.orEmpty() + playIllusionist)
        } else {
            hand.filter { it.cardId in REMOVAL && canKill(it, illusionist) }.forEach {
                sequences += playIllusionist + GameAction.PlayCard(it.id, illusionist.id, null)
            }
        }
        if (illusionist.zone == ZoneEnum.HAND) {
            val prefixes = actions.filterIsInstance<GameAction.PlayCard>().filter { action ->
                val spell = context.entity(action.entityId)
                val target = action.targetEntityId?.let(context::entity)
                spell?.cardId == "REV_939" && target != null && canKill(spell, target) &&
                    (target.controllerId != context.playerId || target.cardId in setOf(BOAR, TENTACLE))
            }
            val originals = sequences.toList()
            for (prefix in prefixes) for (sequence in originals) {
                if (sequence.none { it.entityId == prefix.entityId }) sequences += listOf(prefix) + sequence
            }
        }
        val prep = hand.firstOrNull { it.cardId in PREPARATION }
        if (prep != null && own.none { it.cardId == "EX1_145o" && it.zone == ZoneEnum.PLAY }) {
            for (sequence in sequences.toList()) for (index in sequence.indices) {
                if (context.entity(sequence[index].entityId)?.cardType == CardTypeEnum.SPELL)
                    sequences += sequence.take(index) + GameAction.PlayCard(prep.id, null, null) + sequence.drop(index)
            }
        }
        val coins = hand.filter { it.isCoin || it.cardId == "CFM_630" }.map { GameAction.PlayCard(it.id, null, null) }
        for (sequence in sequences.toList()) for (count in 1..coins.size) {
            sequences += coins.take(count) + sequence
            sequences += sequence.take(1) + coins.take(count) + sequence.drop(1)
        }
        val mana = context.me.availableResources
        return sequences.filter { it.first() in actions }
            .mapNotNull { sequence -> sequenceCost(sequence, context, own)?.let { sequence to it } }
            .filter { it.second <= mana }
            .minWithOrNull(compareBy<Pair<List<GameAction.PlayCard>, Int>> { it.first.size }.thenBy { it.second })?.first?.first()
    }

    /**
     * 计算序列所需的起始费用，区分下一张牌、下一个法术和下一个亡语随从的减费。
     */
    private fun sequenceCost(sequence: List<GameAction.PlayCard>, context: DecisionContext, own: List<EntitySnapshot>): Int? {
        val initialSpike = if (own.any { it.cardId in SPIKE_ENCHANTMENTS && it.zone == ZoneEnum.PLAY }) 2 else 0
        val initialPrep = if (own.any { it.cardId == "EX1_145o" && it.zone == ZoneEnum.PLAY }) 2 else 0
        val initialShambler = if (own.any { it.cardId == "TID_078e" && it.zone == ZoneEnum.PLAY }) 1 else 0
        var spike = initialSpike
        var prep = initialPrep
        var shambler = initialShambler
        var spent = 0
        var needed = 0
        for (action in sequence) {
            val card = context.entity(action.entityId) ?: return null
            val spell = card.cardType == CardTypeEnum.SPELL
            val deathrattle = card.cardId in setOf(ILLUSIONIST, BOAR, TENTACLE)
            val observed = card.cost
            val restored = observed + initialSpike + (if (spell) initialPrep else 0) + (if (deathrattle) initialShambler else 0)
            spent += (restored - spike - (if (spell) prep else 0) - (if (deathrattle) shambler else 0)).coerceAtLeast(0)
            needed = maxOf(needed, spent)
            spike = 0
            if (spell) prep = 0
            if (deathrattle) shambler = 0
            when {
                card.isCoin || card.cardId == "CFM_630" -> spent--
                card.cardId in PREPARATION -> prep = 2
                card.cardId == SHAMBLER -> shambler = 1
                card.cardId == "REV_939" -> spike = 2
            }
        }
        return needed
    }

    private fun canKill(spell: EntitySnapshot, target: EntitySnapshot): Boolean =
        !target.isImmune && !target.isDivineShield && !target.isCantBeTargetedBySpells && !target.isElusive &&
            target.health in 1..3 &&
            (spell.cardId != "SW_412" || target.health == target.maxHealth)

    /**
     * 比较可击杀目标的场面价值；加分小于四十，保留连招与保命动作的优先级。
     */
    private fun removalValue(target: EntitySnapshot): Double {
        val attack = target.attack.toDouble()
        val active = !target.isSilenced
        val value = attack * 4 + target.health.coerceAtLeast(0) + target.cost * 2.0 +
            (if (target.isTaunt) 2 else 0) +
            (if (active && target.isAura) 8 else 0) +
            (if (active && target.isTriggerVisual == true) 6 else 0) +
            (if (active && target.isWindfury) attack * 4 else 0.0) +
            (if (active && target.isPoisonous == true) 6 else 0) +
            (if (active && target.isLifesteal) 4 else 0) +
            (if (active) target.spellPower * 3.0 else 0.0)
        return 40 * value / (40 + value)
    }

    override fun close() { closed = true }

    companion object {
        const val DECK_CODE = "AAEBAYO6AgiErQLw5gLT+QO9gATj0wTc2gSI2QeF6wcL9bsC3+MC590D/u4DofQD958Et7ME9d0E7p4GracGwZcHAAA="
        private const val NZOTH = "BE_017"
        private const val BOAR = "SW_075"
        private const val TENTACLE = "OG_151"
        private const val ILLUSIONIST = "LOOT_412"
        private const val SHAMBLER = "TID_078"
        private val REMOVAL = setOf("SW_412", "REV_939")
        private val PREPARATION = setOf("CORE_EX1_145", "EX1_145")
        private val SPIKE_ENCHANTMENTS = setOf("REV_939e", "REV_939e2")
        private val COMBO = setOf(NZOTH, BOAR, TENTACLE, ILLUSIONIST, SHAMBLER)
        private val DRAW = setOf("TOY_510", "WC_016", "DMF_515", "TSC_916", "TLC_515")
        private val KEEP = setOf("TOY_510", "WC_016", "DMF_515")
    }
}
