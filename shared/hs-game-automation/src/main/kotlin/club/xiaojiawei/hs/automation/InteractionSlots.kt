package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.runtime.ActionSlots
import java.io.IOException

/**
 * 根据连续的日志位置及已提交的随从落位计算视觉采样槽位。
 * @author 肖嘉威
 * @date 2026/11/29 19:53
 */
class InteractionSlots {
    data class TargetPlacement(val sourceEntityId: Int, val position: Int) {
        constructor(action: GameAction.PlayCard, before: GameSnapshot, player: Int) : this(
            action.entityId,
            action.position ?: ActionSlots.board(before, player, player).size
        )
    }

    private var layoutSnapshot: GameSnapshot? = null
    private val orderedRows = mutableMapOf<Pair<Int, ActionSlots.RowEnum>, List<EntitySnapshot>?>()

    fun location(
        snapshot: GameSnapshot,
        player: Int,
        entity: EntitySnapshot,
        placement: TargetPlacement? = null
    ): ActionSlots.Location? {
        if (snapshot.gameType == "GT_BATTLEGROUNDS" && snapshot.battlegrounds(player).phase != BattlegroundsView.PhaseEnum.RECRUIT) return null
        return when {
            entity.zone == ZoneEnum.HAND -> hand(snapshot, player, entity, placement)
            entity.zone == ZoneEnum.PLAY && entity.cardType == CardTypeEnum.HERO ->
                ActionSlots.HeroSlot(entity.controllerId == player, power = false)

            entity.zone == ZoneEnum.PLAY && entity.cardType == CardTypeEnum.HERO_POWER && entity.controllerId == player ->
                ActionSlots.HeroSlot(friendly = true, power = true)

            entity.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION, CardTypeEnum.BATTLEGROUND_SPELL) ->
                board(snapshot, player, entity, placement)

            else -> null
        }
    }

    fun board(
        snapshot: GameSnapshot,
        playerId: Int,
        entity: EntitySnapshot,
        placement: TargetPlacement? = null
    ): ActionSlots.CardSlot? {
        val controller = entity.controllerId
        val side = when {
            controller == playerId -> ActionSlots.RowEnum.FRIENDLY_BOARD
            snapshot.gameType == "GT_BATTLEGROUNDS" -> ActionSlots.RowEnum.SHOP
            else -> ActionSlots.RowEnum.RIVAL_BOARD
        }
        if (controller <= 0) return null
        val row = ordered(snapshot, if (side == ActionSlots.RowEnum.SHOP) playerId else controller, side) ?: return null
        val index = row.indexOfFirst { it.id == entity.id }
        if (index < 0) return null
        if (placement != null && controller == playerId) {
            val source = snapshot.entities[placement.sourceEntityId] ?: return null
            if (source.controllerId != playerId || !ActionSlots.canPlace(snapshot, source)) return null
            if (source.zone == ZoneEnum.HAND) {
                if (placement.position !in 0..row.size) return null
                return ActionSlots.targetAfterInsertion(row, source, placement.position, entity.id)
            } else if (source.zone != ZoneEnum.PLAY) return null
        }
        return ActionSlots.CardSlot(side, index, row.size)
    }

    private fun ordered(snapshot: GameSnapshot, player: Int, row: ActionSlots.RowEnum): List<EntitySnapshot>? {
        if (layoutSnapshot !== snapshot) {
            orderedRows.clear()
            layoutSnapshot = snapshot
        }
        val key = player to row
        if (key !in orderedRows) {
            val cards = when (row) {
                ActionSlots.RowEnum.HAND -> snapshot.player(player).hand
                ActionSlots.RowEnum.SHOP -> snapshot.battlegrounds(player).shop
                ActionSlots.RowEnum.FRIENDLY_BOARD -> ActionSlots.board(snapshot, player, player)
                ActionSlots.RowEnum.RIVAL_BOARD -> snapshot.player(player).board
            }
            orderedRows[key] = cards.takeIf(ActionSlots::hasPositions)
        }
        return orderedRows[key]
    }

    /**
     * 在完整日志行上核对手牌位置，再移除临时落位的来源。
     */
    fun hand(
        snapshot: GameSnapshot, playerId: Int, entity: EntitySnapshot, placement: TargetPlacement? = null
    ): ActionSlots.CardSlot? {
        if (entity.controllerId != playerId || entity.zone != ZoneEnum.HAND) return null
        val hand = ordered(snapshot, playerId, ActionSlots.RowEnum.HAND) ?: return null
        if (placement != null) {
            val source = snapshot.entities[placement.sourceEntityId] ?: return null
            if (source.controllerId != playerId || !ActionSlots.canPlace(snapshot, source)) return null
            if (source.zone == ZoneEnum.HAND) return ActionSlots.remainingHand(snapshot, playerId, source.id, entity.id)
            if (source.zone != ZoneEnum.PLAY) return null
        }
        val index = hand.indexOfFirst { it.id == entity.id }
        if (index < 0) return null
        return ActionSlots.CardSlot(ActionSlots.RowEnum.HAND, index, hand.size)
    }

    companion object {
        fun targetEntity(snapshot: GameSnapshot, id: Int): EntitySnapshot {
            val entity = snapshot.entities[id] ?: throw IOException("目标实体已不存在")
            if (entity.zone != ZoneEnum.HAND && snapshot.gameType != "GT_BATTLEGROUNDS" &&
                entity.cardType !in setOf(CardTypeEnum.MINION, CardTypeEnum.HERO, CardTypeEnum.LOCATION)
            ) throw UnsupportedOperationException("尚不支持此目标类型的边框定位")
            return entity
        }

        fun requirePosition(entity: EntitySnapshot, located: () -> Boolean) {
            if (entity.zone == ZoneEnum.HAND) {
                if (!located()) throw IOException("手牌日志位置未确定")
            } else if (entity.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION, CardTypeEnum.BATTLEGROUND_SPELL)
                && !located()
            ) throw IOException("战场对象顺序未确定")
        }
    }

    fun clear() {
        layoutSnapshot = null
        orderedRows.clear()
    }
}
