package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.PluginLog

/**
 * 根据招募场面推演买入、腾位和打出后的收益，每次仅执行客户端允许的一步。
 * @author 肖嘉威
 * @date 2026/11/19 18:55
 */
internal class CompRecruitStrategySession(private val log: PluginLog, private val plan: RecruitPlan, isBuff: (String) -> Boolean = { false }) : BattlegroundsStrategySession(log, isBuff) {
    override fun choiceScore(context: DecisionContext, entity: EntitySnapshot): Int =
        plan.pick(entity, context.battlegrounds) + strength(entity)

    override fun retentionValue(card: EntitySnapshot, view: BattlegroundsView) = plan.keep(card, view)

    override fun turnActions(view: BattlegroundsView, actions: List<GameAction>): RecruitOptions {
        val tier = plan.targetTier(view)
        val available = if (tier < 6 && view.tavernTier >= tier) actions.filterNot { it is GameAction.UpgradeTavern } else actions
        return plan.turnActions(view, available, isBuff)
    }

    override fun recruit(context: DecisionContext, view: BattlegroundsView, actions: List<GameAction>): GameAction? {
        val board = view.minions
        val hand = view.hand
        val slots = context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7
        val handLimit = context.me.entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10
        val owned = board + hand
        fun card(id: Int) = context.snapshot.entities.getValue(id)
        val triples = TavernTriples(view)
        fun keep(c: EntitySnapshot): Int = strength(c) + if (c.isSilenced) 0 else plan.keep(c, view)
        val sales = actions.filterIsInstance<GameAction.Sell>()
        val strongest = board.maxByOrNull(::strength)
        val weakest = sales.filter {
            val candidate = card(it.entityId)
            candidate != strongest || board.any { other -> other.id != candidate.id && strength(other) >= strength(candidate) }
        }.minByOrNull { keep(card(it.entityId)) }
        fun gain(c: EntitySnapshot): Int {
            val value = plan.pick(c, view) + strength(c)
            if (c.isMagnetic && board.any { plan.magnetTarget(c, it, view) > 0 }) return value
            if (board.size < slots) return value
            return weakest?.let { value - keep(card(it.entityId)) } ?: Int.MIN_VALUE
        }
        val offers = actions.filterIsInstance<GameAction.Buy>().filter { hand.size < handLimit }
        val buys = offers.filter {
            hand.size < handLimit && card(it.entityId).cardType == CardTypeEnum.MINION
        }
        triples.bestBuy(buys, ::keep)?.let { return it }

        val plays = actions.filterIsInstance<GameAction.PlayCard>()
        val merge = plays.mapNotNull { action ->
            val target = action.magneticTargetEntityId?.let(::card) ?: return@mapNotNull null
            val score = plan.magnetTarget(card(action.entityId), target, view)
            if (target in board && score > 0) action to score else null
        }.maxByOrNull { it.second }?.first
        if (merge != null) {
            val receiver = card(merge.magneticTargetEntityId!!)
            if (receiver.compId() == "BG36_506" && !receiver.isSilenced) {
                actions.filterIsInstance<GameAction.UsePower>().firstOrNull {
                    it.entityId == receiver.id && plan.power(receiver, null, view, handLimit) > 0
                }?.let { return it }
            }
            return merge
        }
        plays.filter { action ->
            val source = card(action.entityId)
            source.cardType == CardTypeEnum.MINION && board.size < slots &&
                    plan.canPlay(source, view, handLimit) &&
                    plan.validTarget(source, action.targetEntityId?.let(::card), view)
        }.maxByOrNull { action ->
            val source = card(action.entityId)
            plan.deploy(source, view) + plan.branch(action.choiceEntityId?.let(::card), view) +
                    (action.targetEntityId?.let(::card)?.let(::strength) ?: 0)
        }?.let { return it }

        val bestBuy = buys.filter { plan.canAcquire(card(it.entityId), view) && gain(card(it.entityId)) > 0 }
            .maxByOrNull { gain(card(it.entityId)) }
        // 先拿会被刷新或吞食的核心，再发动；优先处理手牌里的升级，以免囤积多个替代品。
        if (board.size >= slots && weakest != null && hand.any {
                it.cardType == CardTypeEnum.MINION && plan.canPlay(it, view, handLimit) && gain(it) > 0
            }) return weakest
        if (bestBuy != null && plan.pick(card(bestBuy.entityId), view) >= 600) return bestBuy

        // 比较商店购价和卖价，避免卖出后仍然买不起核心。
        val saleValue = weakest?.let { card(it.entityId).tags["BACON_SELL_VALUE"]?.toIntOrNull() ?: 1 } ?: 0
        val affordableAfterSale = view.shop.any { item ->
            val price = (item.tags["BACON_OVERRIDE_BG_COST"]?.toIntOrNull()?.takeIf { it > 0 } ?: 3) -
                    (item.tags["BACON_REDUCE_BUY_COST"]?.toIntOrNull() ?: 0)
            item.cardType == CardTypeEnum.MINION && plan.pick(item, view) >= 600 &&
                    owned.none { it.compId() == item.compId() } && plan.canAcquire(item, view) &&
                    item.tags["BACON_COSTS_HEALTH_TO_BUY"] != "1" && price > view.gold && price <= view.gold + saleValue
        }
        if (buys.isEmpty() && affordableAfterSale && hand.size < handLimit && board.size >= 5 &&
            weakest != null && plan.keep(card(weakest.entityId), view) == 0 &&
            strength(card(weakest.entityId)) <= 12) return weakest

        fun position(): GameAction? {
            val first = board.filterNot { it.isSilenced }.maxByOrNull { plan.position(it, view) } ?: return null
            if (plan.position(first, view) <= 0 || board.first().id == first.id) return null
            return actions.filterIsInstance<GameAction.MoveMinion>().firstOrNull {
                it.entityId == first.id && it.position == 0
            }
        }
        val cycle = sales.filter { plan.cashOut(card(it.entityId), view, handLimit) }
            .minByOrNull { keep(card(it.entityId)) }
        if (cycle != null && plan.beforeSalePosition(card(cycle.entityId))) position()?.let { return it }
        val special = actions.mapNotNull { action ->
            val score = when (action) {
                is GameAction.UsePower -> if (!card(action.entityId).isSilenced)
                    plan.power(card(action.entityId), action.targetEntityId?.let(::card), view, handLimit) else 0
                is GameAction.PlayCard -> {
                    val source = card(action.entityId)
                    val target = action.targetEntityId?.let(::card)
                    val priority = plan.spell(source, target, view, handLimit)
                        ?: commonSpellScore(source, target, view, handLimit, isBuff)
                    if (priority > 0) priority + plan.branch(action.choiceEntityId?.let(::card), view) else 0
                }
                else -> 0
            }
            if (score > 0) action to score else null
        }.maxByOrNull { it.second }?.first
        if (special is GameAction.UsePower && plan.beforePowerPosition(card(special.entityId))) position()?.let { return it }
        if (special != null) return special
        offers.filter { card(it.entityId).cardType == CardTypeEnum.BATTLEGROUND_SPELL && plan.buySpell(card(it.entityId), view) > 0 }
            .maxByOrNull { plan.buySpell(card(it.entityId), view) }?.let { return it }
        if (cycle != null) return cycle

        val pressure = view.hero?.let { it.health + it.armor <= 15 } == true
        if (bestBuy != null && (pressure || plan.pick(card(bestBuy.entityId), view) > 0 || board.size < 5)) return bestBuy
        val upgrade = actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()
        if (!pressure && board.size >= 5 && upgrade != null &&
            view.tavernTier in 1 until minOf(plan.targetTier(view), 1 + view.recruitTurn / 2)
        ) return upgrade
        arrange(board, actions) { plan.position(it, view) < 0 }?.let { return it }
        val preserve = view.shop.filter {
            triples.canAssemble(it) ||
                    (plan.pick(it, view) >= 600 && gain(it) > 0 && owned.none { c -> c.compId() == it.compId() })
        }
        if (preserve.isNotEmpty()) return if (preserve.any { !it.isFrozen })
            actions.filterIsInstance<GameAction.Freeze>().firstOrNull() else null
        if (bestBuy != null && board.size < slots) return bestBuy
        return actions.filterIsInstance<GameAction.Refresh>().firstOrNull()?.takeIf { plan.canRefresh(view) }
    }

    private fun strength(card: EntitySnapshot) = card.attack.coerceAtLeast(0) + card.health.coerceAtLeast(0) +
            (if (card.isDivineShield) card.attack.coerceAtLeast(0) else 0)
}

internal fun EntitySnapshot.compId() = when (cardId) {
    "TB_BaconUps_045", "CORE_LOE_077", "LOE_077" -> "BG_LOE_077"
    "TB_BaconUps_156" -> "BGS_115"
    "TB_BaconUps_162" -> "BGS_123"
    "TB_BaconUps_167" -> "BGS_116"
    "BG34_634_Gt" -> "BG34_634t" // 蓝色多彩幼龙
    "BG34_635_Gt" -> "BG34_635t" // 黑色多彩幼龙
    "BG34_638_Gt" -> "BG34_638t" // 红色多彩幼龙
    "TB_BaconUps_085" -> "BGS_018" // 巨狼戈德林
    "TB_BaconUps_135" -> "BGS_078" // 巨大的金刚鹦鹉
    "TB_BaconUps_123" -> "BGS_071" // 偏折机器人
    "TB_BaconUps_099" -> "BG_BOT_911" // 吵吵模组
    "TB_BaconUps_127" -> "BGS_049" // 白赚赌徒
    "TB_BaconUps_089" -> "BGS_020" // 蛮鱼斥候
    "TB_BaconUps_149" -> "BGS_034" // 青铜守卫
    "TB_BaconUps_154" -> "BGS_040" // 红衣纳迪娜
    "TB_BaconUps_109" -> "BGS_041" // 奥术守护者卡雷苟斯
    "TB_BaconUps_166" -> "BGS_126" // 野火元素
    else -> cardId.replace("_Gt", "t").removeSuffix("_G")
}

internal fun EntitySnapshot.isPremiumMinion() = cardId.endsWith("_G") ||
        cardId.startsWith("TB_BaconUps_") || tags["PREMIUM"] == "1"
