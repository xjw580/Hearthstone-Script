package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.PluginLog

/**
 * 酒馆烈毒鱼人的交换随从、集中增益和手牌召唤策略。
 * @author 肖嘉威
 * @date 2026/11/19 00:05
 */
internal class VenomMurlocStrategySession(private val log: PluginLog, isBuff: (String) -> Boolean = { false }) : BattlegroundsStrategySession(log, isBuff) {
    override fun choiceScore(context: DecisionContext, entity: EntitySnapshot): Int =
        value(entity, context.battlegrounds.minions + context.battlegrounds.hand)

    override fun retentionValue(card: EntitySnapshot, view: BattlegroundsView) =
        if (key(card) in COMPONENTS) value(card, view.minions + view.hand) - strength(card) else 0

    override fun recruit(context: DecisionContext, view: BattlegroundsView, actions: List<GameAction>): GameAction? {
        val board = view.minions
        val hand = view.hand
        val owned = board + hand
        val slots = context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7
        val handLimit = context.me.entity?.tags?.get("MAXHANDSIZE")?.toIntOrNull()?.takeIf { it > 0 } ?: 10
        fun card(id: Int) = context.snapshot.entities.getValue(id)
        val triples = TavernTriples(view)

        val buys = actions.filterIsInstance<GameAction.Buy>().filter { hand.size < handLimit }
        triples.bestBuy(buys) { value(it, owned) }?.let { return it }

        val reserved = reserves(board, hand, slots)
        val boardLimit = slots - reserved.size
        val tank = board.maxWithOrNull(compareBy(::strength).thenBy { -it.id })
        val sells = actions.filterIsInstance<GameAction.Sell>().filter { sale ->
            val source = card(sale.entityId)
            source.id != tank?.id && !(key(source) == BASSGILL && !source.isSilenced && reserved.isNotEmpty())
        }
        val weakest = sells.minByOrNull { value(card(it.entityId), owned) }
        if (board.size > boardLimit) weakest?.let { return it }

        actions.filterIsInstance<GameAction.PlayCard>().filter { action ->
            val source = card(action.entityId)
            when {
                source in reserved -> false
                source.cardType == CardTypeEnum.MINION -> board.size < boardLimit || action.magneticTargetEntityId != null
                else -> source.isCoin || source.cardId == "BG28_168" && board.isNotEmpty()
            }
        }.maxByOrNull { action ->
            val source = card(action.entityId)
            value(source, owned) + if (key(source) == BASSGILL && reserved.isNotEmpty()) 3000 else 0
        }?.let { return it }

        commonSpell(context, view, actions)?.let { return it }

        val incoming = hand.filter { it.cardType == CardTypeEnum.MINION && it !in reserved }
            .maxByOrNull { value(it, owned) }
        if (board.size >= boardLimit && incoming != null && weakest != null &&
            value(incoming, owned) > value(card(weakest.entityId), owned)
        ) return weakest

        val usefulBuy = buys.filter { action ->
            val source = card(action.entityId)
            source.cardType == CardTypeEnum.MINION &&
                    (owned.count { it.cardType == CardTypeEnum.MINION } < slots ||
                            weakest != null && value(source, owned) > value(card(weakest.entityId), owned) ||
                            reserved.isNotEmpty() && murloc(source) && source.attack > reserved.minOf { it.attack })
        }.maxByOrNull { value(card(it.entityId), owned) }
        usefulBuy?.takeIf { key(card(it.entityId)) in COMPONENTS }?.let { return it }

        actions.filterIsInstance<GameAction.UsePower>().filter { action ->
            val source = card(action.entityId)
            val target = action.targetEntityId?.let(::card)
            !source.isSilenced && target != null && target.isControlledBy(context.playerId) && when (key(source)) {
                SEWER -> target.id != source.id && murloc(target) && target in owned
                ESCAPE -> key(target) == VENOM && target in board && !target.isSilenced &&
                        board.any { it.id != target.id && murloc(it) && !venomous(it) }

                else -> false
            }
        }.maxByOrNull { action ->
            val source = card(action.entityId)
            val target = card(action.targetEntityId!!)
            if (key(source) == ESCAPE) 1000000 + if (golden(target)) 1000 else 0
            else strength(target)
        }?.let { return it }

        val upgrade = actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()
        val tier = view.tavernTier
        val healthy = view.hero?.let { it.health + it.armor > 15 } ?: false
        val targetTier = when {
            view.recruitTurn >= 9 && healthy -> 6
            view.recruitTurn >= 7 -> 5
            view.recruitTurn >= 5 -> 4
            view.recruitTurn >= 4 -> 3
            view.recruitTurn >= 2 -> 2
            else -> 1
        }
        if (upgrade != null && tier in 1 until targetTier && board.size >= (if (tier == 1) 1 else 4) &&
            (healthy || usefulBuy == null)
        ) return upgrade
        usefulBuy?.let { return it }
        actions.filterIsInstance<GameAction.ActivateTavernButton>().firstOrNull()?.let { return it }

        // 喷毒鱼人先攻击以传播烈毒；觅食者保留在后排等待召唤。
        arrange(board, actions) { key(it) == BASSGILL }?.let { return it }

        val needed = view.shop.filter { source ->
            triples.canAssemble(source) ||
                    key(source) in COMPONENTS && owned.none { key(it) == key(source) }
        }
        if (needed.isNotEmpty()) {
            if (needed.none { it.isFrozen }) actions.filterIsInstance<GameAction.Freeze>().firstOrNull()
                ?.let { return it }
            return null
        }
        return actions.filterIsInstance<GameAction.Refresh>().firstOrNull()
    }

    private fun reserves(board: List<EntitySnapshot>, hand: List<EntitySnapshot>, slots: Int): List<EntitySnapshot> {
        val active = board.filter { key(it) == BASSGILL && !it.isSilenced }
        val pending = if (active.isEmpty()) hand.filter { key(it) == BASSGILL && !it.isSilenced }
            .maxByOrNull { if (golden(it)) 2 else 1 } else null
        val capacity = (active + listOfNotNull(pending)).sumOf { if (golden(it)) 2 else 1 }
            .coerceAtMost((slots - active.size - if (pending == null) 0 else 1).coerceAtLeast(0))
        return hand.filter { murloc(it) && it.id != pending?.id }
            .sortedWith(compareByDescending<EntitySnapshot> { it.attack }.thenByDescending { it.health }
                .thenBy { it.id })
            .take(capacity)
    }

    private fun value(card: EntitySnapshot, owned: List<EntitySnapshot>): Int {
        val role = key(card)
        val synergy = if (card.isSilenced) 0 else when (role) {
            VENOM -> 1800
            LEEROY -> 1600
            SPORE -> 1300
            SEWER -> if (owned.any { it.id != card.id && murloc(it) }) 1200 else 700
            BASSGILL -> if (owned.any { it.id != card.id && murloc(it) }) 1400 else 400
            ESCAPE -> if (owned.any { key(it) == VENOM && !it.isSilenced }) 1250 else 100
            MATADOR -> 1100
            else -> if (venomous(card)) 1300 else if (murloc(card)) 150 else 0
        }
        val duplicate = role in setOf(SEWER, ESCAPE, BASSGILL) && owned.any {
            it.id != card.id && key(it) == role && !it.isSilenced
        }
        return (if (duplicate) synergy / 2 else synergy) + strength(card) + if (golden(card)) 100 else 0
    }

    private fun strength(card: EntitySnapshot): Int =
        card.attack + card.health.coerceAtLeast(0) + if (card.isDivineShield) card.attack.coerceAtLeast(10) else 0

    private fun venomous(card: EntitySnapshot): Boolean = card.tags["VENOMOUS"]?.toIntOrNull()?.let { it > 0 }
        ?: (!card.isSilenced && key(card) in setOf(VENOM, SPORE))

    private fun murloc(card: EntitySnapshot): Boolean = card.cardType == CardTypeEnum.MINION &&
            (card.cardRace in setOf(CardRaceEnum.MURLOC, CardRaceEnum.ALL) || card.tags["BACON_SUBSET_MURLOC"] == "1" ||
                    key(card) in setOf(VENOM, SEWER, BASSGILL))

    private fun key(card: EntitySnapshot): String = when (card.cardId) {
        "TB_BaconUps_251" -> SPORE
        else -> card.cardId.removeSuffix("_G")
    }

    private fun golden(card: EntitySnapshot): Boolean =
        card.cardId.endsWith("_G") || card.cardId == "TB_BaconUps_251"

    private companion object {
        const val LEEROY = "BG23_318" // 莽神火车王
        const val VENOM = "BG33_318" // 怒胆喷毒鱼人
        const val SEWER = "BG36_700" // 下水道逃生鱼人
        const val BASSGILL = "BG27_556" // 凶饿的觅食者
        const val MATADOR = "BG34_604" // 英勇的逆袭者
        const val ESCAPE = "BG36_243" // 天诞逃生飞龙
        const val SPORE = "BGS_131" // 致命的孢子
        val COMPONENTS = setOf(LEEROY, VENOM, SEWER, BASSGILL, MATADOR, ESCAPE, SPORE)
    }
}
