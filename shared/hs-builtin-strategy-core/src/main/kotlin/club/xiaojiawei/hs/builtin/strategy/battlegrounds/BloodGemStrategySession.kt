package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.PluginLog

/**
 * 手牌宝石的成长、集中增益及机械磁力联动。
 * @author 肖嘉威
 * @date 2026/11/19 00:10
 */
internal class BloodGemStrategySession(private val log: PluginLog, private val mechanical: Boolean = false, isBuff: (String) -> Boolean = { false }) :
    BattlegroundsStrategySession(log, isBuff) {
    override fun choiceScore(context: DecisionContext, entity: EntitySnapshot): Int =
        value(entity, context.battlegrounds.minions + context.battlegrounds.hand)

    override fun retentionValue(card: EntitySnapshot, view: BattlegroundsView) =
        if (key(card) in core()) value(card, view.minions + view.hand) - strength(card).coerceAtMost(400) else 0

    override fun recruit(context: DecisionContext, view: BattlegroundsView, actions: List<GameAction>): GameAction? {
        val board = view.minions
        val hand = view.hand
        val owned = board + hand
        val slots = context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7
        fun card(id: Int) = context.snapshot.entities.getValue(id)
        val triples = TavernTriples(view)

        val handLimit = context.me.entity?.tags?.get("MAXHANDSIZE")?.toIntOrNull()?.takeIf { it > 0 } ?: 10
        val buys = actions.filterIsInstance<GameAction.Buy>().filter { hand.size < handLimit }
        triples.bestBuy(buys) { value(it, owned) }?.let { return it }

        fun usesBuffTarget(action: GameAction.PlayCard, source: EntitySnapshot) =
            action.targetEntityId != null && isTargetedBuff(source, isBuff)
        val plays = actions.filterIsInstance<GameAction.PlayCard>().filter { action ->
            val source = card(action.entityId)
            when {
                source.cardType == CardTypeEnum.MINION -> board.size < slots || action.magneticTargetEntityId != null
                usesBuffTarget(action, source) -> action.targetEntityId?.let(::card)?.let {
                    invocationScore(source, it, view)?.let { score -> score > 0 }
                        ?: (commonSpellScore(source, it, view, handLimit, isBuff) > 0 && (!mechanical || mech(it) || board.none(::mech)))
                } == true

                else -> source.isCoin
            }
        }
        plays.maxByOrNull { action ->
            val source = card(action.entityId)
            val target = action.targetEntityId?.let(::card)
            val merge = action.magneticTargetEntityId?.let(::card)
            when {
                source.cardType == CardTypeEnum.MINION && key(source) in amplifiers() -> 10000 + value(source, owned)
                merge != null -> 9000 + buffTarget(merge)
                usesBuffTarget(action, source) -> 7000 + (invocationScore(source, target, view) ?: target?.let(::buffTarget) ?: 0)
                source.cardType == CardTypeEnum.MINION -> 5000 + value(source, owned) +
                        branchScore(action.choiceEntityId?.let(::card), owned)

                else -> 1000
            }
        }?.let { return it }

        commonSpell(context, view, actions) { action, source -> !usesBuffTarget(action, source) }?.let { return it }

        val sells = actions.filterIsInstance<GameAction.Sell>()
        val carry = board.maxByOrNull(::buffTarget)
        fun replacement(incoming: EntitySnapshot): GameAction.Sell? = sells.filter { action ->
            val existing = card(action.entityId)
            val protected = existing.id == carry?.id || key(existing) in core() && !existing.isSilenced &&
                    board.count { key(it) == key(existing) && !it.isSilenced } == 1
            val upgrade = key(existing) == key(incoming) && value(incoming, owned) > value(existing, owned)
            (!protected || upgrade) && value(incoming, owned) > value(existing, owned)
        }.minByOrNull { value(card(it.entityId), owned) }
        if (board.size >= slots) {
            hand.filter { it.cardType == CardTypeEnum.MINION }.sortedByDescending { value(it, owned) }
                .firstNotNullOfOrNull { replacement(it) }?.let { return it }
        }

        val usefulBuy = buys.filter { action ->
            val source = card(action.entityId)
            if (source.cardType == CardTypeEnum.MINION) {
                owned.count { it.cardType == CardTypeEnum.MINION } < slots || replacement(source) != null ||
                        mechanical && source.isMagnetic && board.any(::mech)
            } else targetedBuff(source) && board.isNotEmpty() &&
                    (!mechanical || board.any { key(it) == COLORFUL && !it.isSilenced })
        }.maxByOrNull { value(card(it.entityId), owned) }
        usefulBuy?.takeIf { key(card(it.entityId)) in core() }?.let { return it }

        val power = actions.filterIsInstance<GameAction.UsePower>().filter { action ->
            val source = card(action.entityId)
            !source.isSilenced && when (key(source)) {
                GEOMANCER -> board.isNotEmpty()
                BANDIT -> hand.isNotEmpty() && hand.all { gem(it) || it.isCoin }
                ESCAPE -> action.targetEntityId?.let(::card)?.let {
                    it in board && key(it) == SMUGGLER && !it.isSilenced
                } == true

                else -> false
            }
        }.maxByOrNull { if (key(card(it.entityId)) == ESCAPE) 2 else 1 }
        if (power != null) {
            // 放不下的宝石会落到最左随从，发动前先确定承接增益的位置。
            if (key(card(power.entityId)) == GEOMANCER && carry != null && board.firstOrNull()?.id != carry.id) {
                actions.filterIsInstance<GameAction.MoveMinion>()
                    .firstOrNull { it.entityId == carry.id && it.position == 0 }?.let { return it }
            }
            return power
        }

        val tier = view.tavernTier
        val healthy = view.hero?.let { it.health + it.armor > 15 } ?: false
        val desiredTier = when {
            view.recruitTurn >= 9 && healthy && board.any { key(it) in core() } -> 6
            view.recruitTurn >= 7 -> 5
            view.recruitTurn >= 5 -> 4
            view.recruitTurn >= 4 -> 3
            view.recruitTurn >= 2 -> 2
            else -> 1
        }
        if (tier in 1 until desiredTier && board.size >= (if (tier == 1) 1 else 4) &&
            (healthy || usefulBuy == null)
        ) actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()?.let { return it }
        usefulBuy?.let { return it }
        actions.filterIsInstance<GameAction.ActivateTavernButton>().firstOrNull()?.let { return it }

        arrange(board, actions) { key(it) in amplifiers() }?.let { return it }
        val preserve = view.shop.filter { source ->
            triples.canAssemble(source) ||
                    key(source) in core() && owned.none { key(it) == key(source) }
        }
        if (preserve.isNotEmpty()) {
            if (preserve.any { !it.isFrozen }) actions.filterIsInstance<GameAction.Freeze>().firstOrNull()
                ?.let { return it }
            return null
        }
        return actions.filterIsInstance<GameAction.Refresh>().firstOrNull()
    }

    private fun branchScore(branch: EntitySnapshot?, owned: List<EntitySnapshot>): Int = when (key(branch)) {
        "BG30_123t" -> if (mechanical && owned.any { key(it) == COLORFUL } && owned.none(::gem)) 100 else 300
        "BG30_123t2" -> if (mechanical && owned.any { key(it) == COLORFUL } && owned.none(::gem)) 300 else 100
        else -> 0
    }

    private fun value(card: EntitySnapshot, owned: List<EntitySnapshot>): Int {
        val role = key(card)
        val synergy = when (role) {
            SMUGGLER -> if (mechanical) 550 else 1600
            SURVEYOR -> 1300
            GEOMANCER -> 1400
            ROOGUG -> if (mechanical) 350 else 1200
            BALINDA -> 1350
            COLORFUL -> if (mechanical) 1700 else 300
            DRONE -> if (mechanical) 1450 else 200
            DRAKKARI -> if (mechanical && owned.any { key(it) in amplifiers() }) 1100 else 100
            RESCUE -> if (mechanical) 700 else 100
            CHAMPION -> if (mechanical) 650 else 1100
            BANDIT, DINER -> 750
            CLEAVE -> if (mechanical) 250 else 1000
            LEEROY -> if (owned.count { it.cardType == CardTypeEnum.MINION } >= 5) 1000 else 200
            ESCAPE -> if (owned.any { key(it) == SMUGGLER }) 900 else 100
            else -> when {
                targetedBuff(card) -> 650
                mechanical && card.isMagnetic -> 950
                mechanical && mech(card) -> 150
                else -> branchScore(card, owned)
            }
        }
        val duplicate = role in core() && owned.any {
            it.id != card.id && key(it) == role &&
                    (it.cardId.endsWith("_G") || !card.cardId.endsWith("_G"))
        }
        return (if (card.isSilenced) 0 else if (duplicate) synergy / 2 else synergy) +
                strength(card).coerceAtMost(400) + if (card.cardId.endsWith("_G")) 150 else 0
    }

    private fun buffTarget(card: EntitySnapshot): Int = when {
        mechanical && mech(card) -> 2000 + (if (card.isDivineShield) 150 else 0) + strength(card)
        !mechanical && key(card) == CLEAVE -> 2000 + strength(card)
        !mechanical && key(card) == ROOGUG && !card.isSilenced -> 1600 + strength(card)
        else -> (if (card.isDivineShield) 150 else 0) + strength(card)
    }

    private fun strength(card: EntitySnapshot) = card.attack + card.health.coerceAtLeast(0)
    private fun key(card: EntitySnapshot?) = card?.cardId?.replace("_Gt", "t")?.removeSuffix("_G")
    private fun mech(card: EntitySnapshot) = card.cardRace in setOf(CardRaceEnum.MECHANICAL, CardRaceEnum.ALL) ||
            card.tags["BACON_SUBSET_MECH"] == "1" || key(card) in setOf(COLORFUL, DRONE, RESCUE)

    private fun core() = if (mechanical) setOf(COLORFUL, DRONE, BALINDA, SURVEYOR, GEOMANCER)
    else setOf(SMUGGLER, SURVEYOR, GEOMANCER, ROOGUG, BALINDA)

    private fun amplifiers() = core() + setOf(CHAMPION, DRAKKARI)

    private companion object {
        const val ROOGUG = "BG28_583"
        const val SURVEYOR = "BG30_121"
        const val SMUGGLER = "BG33_885"
        const val GEOMANCER = "BG36_370"
        const val CHAMPION = "BG23_017"
        const val CLEAVE = "BG26_817"
        const val BANDIT = "BG28_582"
        const val BALINDA = "BG35_883"
        const val COLORFUL = "BG36_853"
        const val DRONE = "BG26_152"
        const val DRAKKARI = "BG26_ICC_901"
        const val RESCUE = "BG36_854"
        const val DINER = "BG30_123"
        const val ESCAPE = "BG36_243"
        const val LEEROY = "BG23_318"
    }
}
