package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.sdk.ChoiceContext
import club.xiaojiawei.hs.sdk.DecisionContext

/**
 * 时空扭曲酒馆的购买与保留标记决策。
 * @author 肖嘉威
 * @date 2026/12/2 17:34
 */
internal fun timewarpPurchase(
    context: DecisionContext,
    choice: ChoiceContext,
    rejected: Set<GameAction>,
    choiceScore: (EntitySnapshot) -> Int,
): EntitySnapshot? {
    val view = context.battlegrounds
    val available = choice.candidates.filter {
        GameAction.Choose(choice.offer.id, listOf(it.id)) !in rejected
    }
    val exit = available.singleOrNull { it.cardId == BattlegroundsActions.LEAVE_TIMEWARP }
    val offers = available.filter { it != exit }
    if (offers.isEmpty()) return exit
    if (offers.any { it.timewarpPrice == null }) return null
    val balance = view.chronum ?: if (offers.all { it.timewarpPrice == 0 }) 0 else return null

    val board = view.minions
    fun combatValue(card: EntitySnapshot): Int {
        val attack = card.attack.coerceAtLeast(0)
        val health = card.health.coerceAtLeast(0)
        return attack + health + (if (card.isDivineShield) attack else 0) +
                (if (card.isReborn) attack + 1 else 0) + (if (card.isWindfury) attack else 0)
    }

    val weakest = if (board.size >= 7) board.minOf(::combatValue) else 0
    val handLimit = context.me.entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10
    val majorTurn = context.snapshot.gameEntity?.tags?.get("BACON_TIMEWARP_TURN2_TOOLTIP")?.toIntOrNull() ?: 9
    val saveValue = if (exit != null && view.recruitTurn < majorTurn) view.tavernTier.coerceAtLeast(1) * 2 else 0

    // 每种可达开销只保留收益最高的商品组合。一次仅提交其中一项，下一份货架重新决策。
    data class Purchase(val gain: Int, val first: EntitySnapshot?)

    val purchases = mutableMapOf(0 to Purchase(0, null))
    for (card in offers) {
        val price = requireNotNull(card.timewarpPrice)
        if (price > balance) continue
        val tier = card.intTag("TECH_LEVEL").coerceAtLeast(0)
        val routeValue = (choiceScore(card) - card.attack - card.health.coerceAtLeast(0)).coerceIn(0, 1600) / 20
        val value = if (card.cardType == CardTypeEnum.MINION) {
            val tribe = card.cardRace
            val synergy = if (tribe == CardRaceEnum.UNKNOWN || tribe == CardRaceEnum.INVALID) 0 else board.count {
                it.cardRace == tribe || it.cardRace == CardRaceEnum.ALL || tribe == CardRaceEnum.ALL
            }
            val gain = (combatValue(card) - weakest).coerceAtLeast(0) + synergy * 2 + tier + routeValue
            eternusPurchaseValue(card, view, handLimit, gain)
        } else when {
            card.cardId == "BG34_Treasure_300" -> saveValue
            card.cardId == "BG34_Treasure_934" -> card.intTag("TAG_SCRIPT_DATA_NUM_1")
            "_HeroPowerSpell_" in card.cardId -> 1 + tier * 2 + routeValue
            else -> eternusPurchaseValue(
                card,
                view,
                handLimit,
                1 + tier * 2 + routeValue + if (card.isDiscover) 4 else 0
            )
        }
        for ((spent, previous) in purchases.toList()) {
            if (price > balance - spent) continue
            val cost = spent + price
            val gain = previous.gain + value
            if (gain > (purchases[cost]?.gain ?: Int.MIN_VALUE)) {
                purchases[cost] = Purchase(gain, previous.first ?: card)
            }
        }
    }
    val best = purchases.maxBy { (spent, plan) -> plan.gain - spent * saveValue }.value.first
    return best ?: exit
}
