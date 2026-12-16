package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext

private const val RENO = "TB_BaconShop_HP_046"
private const val DIVINE_SHIELD = "TB_BaconShop_HP_010"
private const val GALAKROND = "TB_BaconShop_HP_011"
private const val REBORN = "TB_BaconShop_HP_024"
private const val RAFAAM = "TB_BaconShop_HP_053"
private const val TAVERN_DISCOVERY = "TB_BaconShop_HP_047"
private const val STRATEGIC_EDGE = "BG37_HERO_300p"
private const val DAWN_OF_THE_INFINITE = "BG37_HERO_301p"
private val refreshPowers = setOf("TB_BaconShop_HP_028", "TB_BaconShop_HP_077")
private val evaluatedPowers = refreshPowers + setOf(RENO, DIVINE_SHIELD, GALAKROND, REBORN, RAFAAM, TAVERN_DISCOVERY, STRATEGIC_EDGE,
    "TB_BaconShop_HP_001", "TB_BaconShop_HP_702")

internal fun evaluatedHeroPower(id: String, isBuff: (String) -> Boolean) =
    id.isNotEmpty() && (id in evaluatedPowers || isBuff(id))

private fun EntitySnapshot.displayedAmount(): Int? =
    (tags["TAG_SCRIPT_DATA_NUM_1"] ?: tags["2"])?.toIntOrNull()

internal fun eternusPurchaseValue(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int, value: Int): Int {
    if (view.recruitTurn != 1) return value
    val power = view.snapshot.entities.values.firstOrNull {
        it.cardId == DAWN_OF_THE_INFINITE && it.zone == ZoneEnum.PLAY && it.isControlledBy(view.playerId)
    } ?: return value
    val remaining = power.displayedAmount() ?: 45
    if (remaining <= 0) return value

    // 锁牌期间无法贡献场面，手牌越满，占用下一格手牌的代价越高。
    val freeSlots = handLimit - view.hand.size
    if (freeSlots <= 1) return 0
    val delayedStats = if (card.cardType == CardTypeEnum.MINION) card.attack + card.health.coerceAtLeast(0) else 0
    val lockCost = (delayedStats.coerceAtLeast(0) / 2 + handLimit / freeSlots) * remaining.coerceAtMost(45) / 45
    return value - lockCost
}

/**
 * 根据招募动作的金币开销、商店机会和阵容留场价值选择英雄技能。
 * @author 肖嘉威
 * @date 2026/11/20 23:26
 */
internal class TavernHeroPower(
    private val context: DecisionContext,
    private val recruit: GameAction?,
    private val retention: (EntitySnapshot) -> Int,
) {
    private val view = context.battlegrounds
    private val triples = TavernTriples(view)
    private val board = view.minions
    private val hand = view.hand
    private val purchase = (recruit as? GameAction.Buy)?.let { context.entity(it.entityId) }
    private val handLimit = context.me.entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10

    fun choose(powers: List<GameAction.UsePower>): GameAction.UsePower? {
        // 出牌、腾位和流派发动会改变可选目标；结算后用新的客户端选项重算。
        if (recruit is GameAction.Sell || recruit is GameAction.ActivateTavernButton) return null
        if (purchase != null && triples.canAssemble(purchase)) return null
        return powers.mapNotNull { action ->
            val power = context.entity(action.entityId) ?: return@mapNotNull null
            if (power.isSilenced || power.cost > view.gold) return@mapNotNull null
            val target = action.targetEntityId?.let(context::entity)
            if (recruit is GameAction.UsePower && !(power.cardId == RENO && target?.id == recruit.entityId)) {
                return@mapNotNull null
            }
            if (recruit is GameAction.PlayCard && !(power.cardId == RENO && target?.compId() == RecruitPlan.BRANN &&
                    context.entity(recruit.entityId)?.isBattlecry == true)) return@mapNotNull null
            val benefit = benefit(power, target)
            val gain = benefit - opportunityCost(power)
            if (gain > 0) action to gain else null
        }.maxByOrNull { it.second }?.first
    }

    private fun benefit(power: EntitySnapshot, target: EntitySnapshot?): Int {
        val id = power.cardId
        if (id == GALAKROND) {
            if (target == null || target !in view.shop || target.cardType != CardTypeEnum.MINION ||
                target == purchase || triples.canAssemble(target) || retained(target) >= 600) return 0
            return 45 + 20 * (target.intTag("TECH_LEVEL") ?: 0)
        }
        if (id in refreshPowers) {
            if (recruit is GameAction.Freeze || purchase != null || view.shop.any {
                    triples.canAssemble(it) || retained(it) >= 600
                }) return 0
            return if (recruit == null || recruit is GameAction.Refresh || recruit is GameAction.MoveMinion) 90 else 0
        }
        if (id == STRATEGIC_EDGE) {
            if (hand.size >= handLimit) return 0
            // 两项都买得起时，先买随从可提升本次发现的等级。
            if (purchase?.cardType == CardTypeEnum.MINION && view.gold - buyPrice(purchase) >= power.cost) return 0
            val tier = power.displayedAmount() ?: 1
            return 40 + 25 * tier
        }
        if (id == RAFAAM || id == TAVERN_DISCOVERY) {
            if (hand.size >= handLimit) return 0
            return when (id) {
                RAFAAM -> if (board.any { it.attack > 0 }) 120 else 0
                else -> if (recruit is GameAction.UpgradeTavern) 0 else 60 + 15 * view.tavernTier
            }
        }
        if (target == null || target !in board) return 0
        val value = targetValue(id, target)
        if (purchase != null && purchase.cardType == CardTypeEnum.MINION &&
            targetValue(id, purchase) > value) return 0
        return value
    }

    private fun targetValue(id: String, card: EntitySnapshot): Int {
        val keep = retained(card)
        val stats = (card.attack + card.health.coerceAtLeast(0)).coerceIn(0, 80)
        val lastingValue = keep.coerceIn(0, 1600) / 10
        return when (id) {
            RENO -> if (card.isPremiumMinion() || card.isSilenced || keep < 600) 0 else 180 + lastingValue
            DIVINE_SHIELD -> if (card.isDivineShield) 0 else 35 + lastingValue + card.attack.coerceIn(0, 100)
            REBORN -> if (card.isReborn) 0 else 30 + card.attack.coerceIn(0, 70) + (if (card.isDeathrattle) 100 else 0)
            else -> 30 + lastingValue + stats + (if (card.isDivineShield || card.isWindfury) 20 else 0)
        }
    }

    private fun opportunityCost(power: EntitySnapshot): Int {
        if (purchase != null) {
            if (power.cardId == "TB_BaconShop_HP_001" && view.gold >= buyPrice(purchase) + power.cost)
                return Int.MAX_VALUE // 购买可提升打磨利刃的加成。
            if (view.gold - power.cost < buyPrice(purchase)) {
                if (retained(purchase) >= 600) return Int.MAX_VALUE
                return if (board.size < 4) 150 else 85
            }
        }
        if (recruit is GameAction.UpgradeTavern && power.cost > 0) {
            val upgradeCost = context.entity(recruit.entityId)?.tags?.get("COST")?.toIntOrNull()
            if (upgradeCost == null || view.gold - power.cost < upgradeCost) return 150
        }
        return 0
    }

    private fun retained(card: EntitySnapshot) =
        if (card.isSilenced || card.cardType != CardTypeEnum.MINION) 0 else retention(card)

}

internal fun buyPrice(card: EntitySnapshot): Int {
    if (card.tags["BACON_COSTS_HEALTH_TO_BUY"] == "1") return 0
    val base = card.tags["BACON_OVERRIDE_BG_COST"]?.toIntOrNull()?.takeIf { it > 0 }
        ?: if (card.cardType == CardTypeEnum.MINION) 3 else card.cost
    return (base - card.intTag("BACON_REDUCE_BUY_COST")).coerceAtLeast(0)
}
