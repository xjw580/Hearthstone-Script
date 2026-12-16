package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.PluginLog

/**
 * 酒馆法强龙的招募、战吼循环和相邻站位策略。
 * @author 肖嘉威
 * @date 2026/11/19 00:02
 */
internal class SpellDragonStrategySession(private val log: PluginLog, isBuff: (String) -> Boolean = { false }) : BattlegroundsStrategySession(log, isBuff) {
    override fun choiceScore(context: DecisionContext, entity: EntitySnapshot): Int =
        value(entity, context.battlegrounds.minions + context.battlegrounds.hand)

    override fun retentionValue(card: EntitySnapshot, view: BattlegroundsView) =
        if (key(card) in CORE) value(card, view.minions + view.hand) - strength(card).coerceAtMost(400) else 0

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

        val plays = actions.filterIsInstance<GameAction.PlayCard>().filter { action ->
            val source = card(action.entityId)
            if (source.cardType == CardTypeEnum.MINION) {
                (board.size < slots || action.magneticTargetEntityId != null) &&
                        (key(source) != BLUE_WHELP || hand.size - 1 + blueCards(source, board) <= handLimit)
            } else {
                source.cardId in BUFF_SPELLS && board.isNotEmpty() || source.isCoin
            }
        }
        plays.maxByOrNull { action ->
            val source = card(action.entityId)
            when {
                key(source) == BRANN && hand.any(::whelp) -> 8000
                whelp(source) -> 4000 + value(source, owned)
                source.cardType == CardTypeEnum.MINION -> 2000 + value(source, owned)
                else -> 1000
            }
        }?.let { return it }

        commonSpell(context, view, actions)?.let { return it }

        val sells = actions.filterIsInstance<GameAction.Sell>()
        fun replacement(incoming: EntitySnapshot): GameAction.Sell? = sells.filter { action ->
            val existing = card(action.entityId)
            val sameRoleUpgrade = key(existing) == key(incoming) && value(incoming, owned) > value(existing, owned)
            val protected = key(existing) in CORE && !existing.isSilenced &&
                    board.count { key(it) == key(existing) && !it.isSilenced } == 1
            (!protected || sameRoleUpgrade) &&
                    (whelp(incoming) && !whelp(existing) || value(incoming, owned) > value(existing, owned))
        }.minByOrNull { retention(card(it.entityId), board) }

        // 战吼完成的幼龙可出售，保留六个核心随从和一个循环空位。
        if (board.size >= slots) {
            val incoming = hand.filter { it.cardType == CardTypeEnum.MINION }
                .maxByOrNull { if (whelp(it)) 4000 else value(it, owned) }
            val spentWhelp = sells.filter { whelp(card(it.entityId)) }
                .minByOrNull { strength(card(it.entityId)) }
            if (incoming != null || board.any { key(it) in GENERATORS }) {
                spentWhelp?.let { return it }
            }
            incoming?.let { replacement(it) }?.let { return it }
        }

        // 已在商店中的组件先买入，避免先发动或升本后失去购买金币。
        val usefulBuy = buys.filter { action ->
            val source = card(action.entityId)
            source.cardType == CardTypeEnum.MINION &&
                    (owned.count { it.cardType == CardTypeEnum.MINION } < slots || replacement(source) != null)
        }.maxByOrNull { action ->
            val source = card(action.entityId)
            value(source, owned) + if (triples.copies(source) == 1 && key(source) in CORE) 100 else 0
        }
        usefulBuy?.takeIf { key(card(it.entityId)) in COMPONENTS }?.let { return it }

        actions.filterIsInstance<GameAction.UsePower>().filter { action ->
            val source = card(action.entityId)
            val target = action.targetEntityId?.let(::card)
            if (source.isSilenced) false else when (key(source)) {
                ESCAPE -> target != null && target.isControlledBy(context.playerId) &&
                        target in board && !target.isSilenced && when (key(target)) {
                    BRONZE -> hand.size + (if (golden(source)) 2 else 1) *
                            (if (golden(target)) 2 else 1) <= handLimit

                    CRIMSON -> true
                    BROODMOTHER -> !target.isDivineShield
                    else -> false
                }

                MOUNT -> hand.size + (if (golden(source)) 2 else 1) <= handLimit
                else -> false
            }
        }.maxByOrNull { action ->
            val target = action.targetEntityId?.let(::card)
            when (target?.let(::key)) {
                CRIMSON -> if (board.any { key(it) == BRONZE && !it.isSilenced }) 600 else 300
                BRONZE -> 400
                BROODMOTHER -> 100
                else -> 200
            } + if (target != null && golden(target)) 50 else 0
        }?.let { return it }

        val upgrade = actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()
        val tier = view.tavernTier
        val healthy = view.hero?.let { it.health + it.armor > 15 } ?: false
        val targetTier = when {
            view.recruitTurn >= 9 && healthy && board.any { key(it) == BRONZE } -> 6
            view.recruitTurn >= 7 -> 5
            view.recruitTurn >= 5 -> 4
            view.recruitTurn >= 4 -> 3
            view.recruitTurn >= 2 -> 2
            else -> 1
        }
        if (upgrade != null && tier in 1 until targetTier &&
            board.size >= (if (tier == 1) 1 else 4) && (healthy || usefulBuy == null)
        ) return upgrade
        usefulBuy?.let { return it }

        actions.filterIsInstance<GameAction.ActivateTavernButton>().firstOrNull()?.let { return it }
        arrange(board, actions) { key(it) == POET }?.let { return it }

        val shop = view.shop
        val preserve = shop.any { source ->
            !source.isFrozen && (triples.canAssemble(source) ||
                    key(source) in CORE && owned.none { key(it) == key(source) })
        }
        if (preserve) {
            actions.filterIsInstance<GameAction.Freeze>().firstOrNull()?.let { return it }
            return null
        }
        // 冻结是切换动作；保留中的组件既不反复解冻，也不通过刷新丢弃。
        if (shop.any {
                it.isFrozen && (triples.canAssemble(it) ||
                        key(it) in CORE && owned.none { item -> key(item) == key(it) })
            }
        ) return null
        return actions.filterIsInstance<GameAction.Refresh>().firstOrNull()
    }

    private fun value(card: EntitySnapshot, owned: List<EntitySnapshot>): Int {
        val role = key(card)
        fun has(id: String) = owned.any { key(it) == id && !it.isSilenced }
        val synergy = when (role) {
            BRONZE -> 1300
            ESCAPE -> if (has(BRONZE) || has(CRIMSON)) 1400 else 850
            CRIMSON -> if (has(BRONZE)) 1600 else 1100
            POET -> if (has(CRIMSON) || has(ARCANIST)) 1300 else 800
            ARCANIST -> if (has(POET)) 1200 else 700
            BRANN -> if (has(BRONZE) || has(MOUNT) || owned.any(::whelp)) 1250 else 300
            MOUNT -> if (has(BRONZE) && has(ESCAPE)) 450 else 900
            FEL -> 650
            BROODMOTHER -> 600
            RED_WHELP, BLACK_WHELP -> 1000
            BLUE_WHELP -> 750
            in WHELPS -> 700
            else -> if (dragon(card)) 100 else 0
        }
        val duplicate = role in COMPONENTS && owned.any {
            it.id != card.id && key(it) == role &&
                    (golden(it) || !golden(card))
        }
        return (if (card.isSilenced) 0 else if (duplicate) synergy / 2 else synergy) +
                strength(card).coerceAtMost(400) + if (golden(card)) 150 else 0
    }

    private fun retention(card: EntitySnapshot, board: List<EntitySnapshot>): Int =
        if (whelp(card)) strength(card).coerceAtMost(100) else value(card, board)

    private fun strength(card: EntitySnapshot): Int =
        card.attack + card.health.coerceAtLeast(0) + (if (card.isDivineShield) 8 else 0) + (if (card.isWindfury) 4 else 0)

    private fun blueCards(card: EntitySnapshot, board: List<EntitySnapshot>): Int =
        (if (golden(card)) 2 else 1) * (board.filter { key(it) == BRANN && !it.isSilenced }
            .maxOfOrNull { if (golden(it)) 3 else 2 } ?: 1)

    private fun key(card: EntitySnapshot): String = when (val id = card.cardId) {
        "TB_BaconUps_045", "LOE_077", "CORE_LOE_077" -> BRANN
        else -> id.replace("_Gt", "t").removeSuffix("_G")
    }

    private fun golden(card: EntitySnapshot): Boolean = card.cardId.let {
        it.endsWith("_G") || it.endsWith("_Gt") || it == "TB_BaconUps_045"
    }

    private fun whelp(card: EntitySnapshot): Boolean = key(card) in WHELPS

    private fun dragon(card: EntitySnapshot): Boolean = card.cardRace in setOf(CardRaceEnum.DRAGON, CardRaceEnum.ALL) ||
            card.tags["BACON_SUBSET_DRAGON"] == "1" || key(card) in COMPONENTS - BRANN || whelp(card)

    private companion object {
        const val POET = "BG29_813" // 执念诗心龙
        const val CRIMSON = "BG36_241" // 赤红守备巨龙
        const val BRONZE = "BG36_242" // 青铜时光行者
        const val ESCAPE = "BG36_243" // 天诞逃生飞龙
        const val ARCANIST = "BG36_245" // 符文奥术师
        const val BRANN = "BG_LOE_077" // 布莱恩·铜须
        const val MOUNT = "BG36_240" // 受雇坐骑
        const val FEL = "BG32_821" // 邪火咒龙
        const val BROODMOTHER = "BG36_849" // 英勇的巢母
        const val BLUE_WHELP = "BG34_634t"
        const val BLACK_WHELP = "BG34_635t"
        const val RED_WHELP = "BG34_638t"
        val CORE = setOf(POET, CRIMSON, BRONZE, ESCAPE, ARCANIST, BRANN)
        val COMPONENTS = CORE + setOf(MOUNT, FEL, BROODMOTHER)
        val GENERATORS = setOf(BRONZE, ESCAPE, MOUNT)
        val WHELPS = setOf(BLUE_WHELP, BLACK_WHELP, "BG34_636t", "BG34_637t", RED_WHELP)
        val BUFF_SPELLS = setOf("BG28_168", "BG36_246")
    }
}
