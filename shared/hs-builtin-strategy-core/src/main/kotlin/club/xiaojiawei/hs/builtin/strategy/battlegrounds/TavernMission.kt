package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.sdk.DecisionContext

/**
 * 按已观测的使命进度安排招募操作。
 * @author 肖嘉威
 * @date 2026/12/2 17:21
 */
internal class TavernMission(private val context: DecisionContext) {
    private val view = context.battlegrounds

    fun choose(
        selected: GameAction,
        actions: List<GameAction>,
        isBuff: (String) -> Boolean,
        retention: (EntitySnapshot) -> Int
    ): GameAction {
        if (selected is GameAction.PlayCard) {
            val card = context.entity(selected.entityId) ?: return selected
            val targetedBuff = isTargetedBuff(card, isBuff)
            if (!targetedBuff && selected.magneticTargetEntityId == null) return selected
            val targets = actions.filterIsInstance<GameAction.PlayCard>().filter {
                it.entityId == selected.entityId && it.choiceEntityId == selected.choiceEntityId &&
                        (it.magneticTargetEntityId != null) == (selected.magneticTargetEntityId != null)
            }

            fun completion(action: GameAction.PlayCard): Int {
                val id = action.magneticTargetEntityId ?: action.targetEntityId ?: return 0
                val target = view.minions.firstOrNull { it.id == id } ?: return 0
                if (!target.hasOpenMission()) return 0
                val parameter = target.firstParameter() ?: return 0
                return when (target.compId()) {
                    "BG37_170" -> if (parameter == 1 && action.magneticTargetEntityId != null) target.attack + target.health else 0
                    "BG37_037" -> if (parameter == 1 && targetedBuff) 1 else 0
                    "BG35_814", "BG37_314" -> {
                        val gain = when {
                            action.magneticTargetEntityId != null -> card.attack
                            gem(card) || card.cardId in ELEMENTAL_INVOCATIONS -> card.firstParameter() ?: return 0
                            else -> return 0
                        }
                        if (parameter - target.attack in 1..gain) 1 else 0
                    }

                    else -> 0
                }
            }

            val best = targets.maxByOrNull(::completion)
            return if (best != null && completion(best) > completion(selected)) best else selected
        }
        if (selected !is GameAction.Sell) return selected
        val seller = context.entity(selected.entityId) ?: return selected
        if (!seller.hasOpenMission()) return selected
        val handLimit = context.me.entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10
        val free = handLimit - view.hand.size
        val buyBeforeSale = when (seller.compId()) {
            "BG37_001" -> seller.firstParameter() == 1 && free >= (if (seller.isPremiumMinion()) 3 else 2)
            "BG37_516" -> seller.firstParameter() == 1 && free >= 1
            else -> false
        }
        if (buyBeforeSale) {
            val purchase = actions.filterIsInstance<GameAction.Buy>().mapNotNull { action ->
                val card = context.entity(action.entityId) ?: return@mapNotNull null
                if (card.cardId == "BG34_BlackMarket_Skip" || card.booleanTag("BACON_COSTS_HEALTH_TO_BUY")) return@mapNotNull null
                val cost = buyPrice(card)
                val value = retention(card)
                val rewardCards = if (seller.compId() == "BG37_001" && seller.isPremiumMinion()) 2 else 1
                val resale = if (card.cardType == CardTypeEnum.MINION) card.tags["BACON_SELL_VALUE"]?.toInt() ?: 1 else 0
                if (value <= 0 && cost - resale > 3 * rewardCards) return@mapNotNull null
                action to (value + card.attack + card.health + resale - cost)
            }.maxByOrNull { it.second }
            if (purchase != null) return purchase.first
        }
        val boardLimit = context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7
        if (seller.compId() == "BG37_400" && view.minions.size == boardLimit - 1) {
            return actions.filterIsInstance<GameAction.PlayCard>().filter {
                it.magneticTargetEntityId == null && context.entity(it.entityId)?.cardType == CardTypeEnum.MINION
            }.maxByOrNull { retention(context.snapshot.entities.getValue(it.entityId)) } ?: selected
        }
        return selected
    }

    private fun EntitySnapshot.firstParameter() = (tags["TAG_SCRIPT_DATA_NUM_1"] ?: tags["2"])?.toIntOrNull()

    private fun EntitySnapshot.hasOpenMission() =
        !isSilenced && (tags["USE_ALTERNATE_CARD_TEXT"] ?: tags["955"] ?: "0") == "0"
}
