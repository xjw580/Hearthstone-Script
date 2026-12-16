package club.xiaojiawei.hs.api

/**
 * 主动随从能力的卡牌顺序与来源绑定。
 * @author 肖嘉威
 * @date 2026/10/31 12:16
 */
object MinionAbilities {
    /**
     * 查询来源卡牌对应的子能力卡牌编号。
     */
    fun cards(sourceCardId: CardId?): List<CardId> = when (sourceCardId) {
        "BE_017" -> listOf("BE_017t5", "BE_017t4", "BE_017t3", "BE_017t6")
        else -> emptyList()
    }

    /**
     * 查找指定子能力在来源实体能力列表中的索引；无法确定时返回 null。
     */
    fun index(state: GameSnapshot, sourceId: EntityId, abilityId: EntityId): Int? {
        val source = state.entities[sourceId] ?: return null
        val ability = state.entities[abilityId] ?: return null
        if (source.cardType != CardTypeEnum.MINION || source.zone != ZoneEnum.PLAY ||
            ability.tags["PARENT_CARD"] != sourceId.toString() || ability.controllerId != source.controllerId ||
            ability.zone != ZoneEnum.SETASIDE
        ) return null
        return cards(source.cardId).indexOf(ability.cardId).takeIf { it >= 0 }
    }
}
