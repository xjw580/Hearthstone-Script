package club.xiaojiawei.hs.api

/**
 * 磁力合体的目标与落位规则。
 * @author 肖嘉威
 * @date 2026/11/18 00:15
 */
object Magnetic {
    /**
     * 查询手牌磁力随从可合体的友方机械；动作仍须由当前客户端选项授权。
     */
    fun targets(state: GameSnapshot, playerId: PlayerId, sourceId: EntityId): List<EntitySnapshot> {
        val source = state.entities[sourceId] ?: return emptyList()
        if (!source.isControlledBy(playerId) || source.zone != ZoneEnum.HAND ||
            source.cardType != CardTypeEnum.MINION || !source.isMagnetic
        ) return emptyList()
        return state.player(playerId).minions.filter {
            !it.isDormant && !it.isUntouchable && (it.cardRace in setOf(CardRaceEnum.MECHANICAL, CardRaceEnum.ALL) ||
                    it.tags["BACON_SUBSET_MECH"] == "1")
        }
    }

    /**
     * 校验合体目标与当前站位一致；目标离场、失去机械种族或位置变化时返回 null。
     */
    fun target(state: GameSnapshot, playerId: PlayerId, action: GameAction.PlayCard): EntitySnapshot? {
        val target = targets(state, playerId, action.entityId).firstOrNull { it.id == action.magneticTargetEntityId }
            ?: return null
        return target.takeIf { state.player(playerId).board.indexOfFirst { card -> card.id == it.id } == action.position }
    }

    internal fun variants(state: GameSnapshot, playerId: PlayerId, action: GameAction): List<GameAction> {
        if (action !is GameAction.PlayCard || action.targetEntityIds.isNotEmpty() || action.choiceEntityId != null ||
            state.entities[action.entityId]?.isMagnetic != true
        ) return listOf(action)
        val player = state.player(playerId)
        val targets = targets(state, playerId, action.entityId)
        val merges = targets.map { target ->
            GameAction.PlayCard(
                action.entityId,
                emptyList(),
                player.board.indexOfFirst { it.id == target.id },
                null,
                target.id
            )
        }
        val slots = player.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7
        return if (player.board.size < slots) listOf(action) + merges else merges
    }
}
