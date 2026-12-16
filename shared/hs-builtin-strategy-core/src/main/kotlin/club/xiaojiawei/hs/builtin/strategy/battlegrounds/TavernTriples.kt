package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*

internal const val DOUBLE_TIME = "BG34_HERO_002p"

internal fun BattlegroundsView.hasDoubleTime() = snapshot.entities.values.any {
    it.cardId == DOUBLE_TIME && it.cardType == CardTypeEnum.HERO_POWER &&
        it.isControlledBy(playerId) && it.zone == ZoneEnum.PLAY && !it.isSilenced
}

/**
 * 按商店随从的三连候选标签选择购买目标。
 * @author 肖嘉威
 * @date 2026/11/20 23:52
 */
internal class TavernTriples(private val view: BattlegroundsView) {
    private val owned = view.minions + view.hand

    private fun normal(card: EntitySnapshot) = card.cardType == CardTypeEnum.MINION &&
            card.cardId.isNotBlank() && !card.isPremiumMinion() && !card.cardId.endsWith("_Gt")

    fun copies(card: EntitySnapshot) = if (normal(card))
        owned.count { it.cardId == card.cardId && normal(it) } else 0

    fun canAssemble(card: EntitySnapshot) = card.isBaconTripleCandidate

    fun bestBuy(offers: List<GameAction.Buy>, value: (EntitySnapshot) -> Int): GameAction.Buy? {
        fun card(buy: GameAction.Buy) = view.snapshot.entities.getValue(buy.entityId)
        return offers.filter { canAssemble(card(it)) }.maxByOrNull { value(card(it)) }
    }
}
