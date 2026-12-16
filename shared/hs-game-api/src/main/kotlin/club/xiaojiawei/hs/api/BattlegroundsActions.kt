package club.xiaojiawei.hs.api

/**
 * 将酒馆客户端的操作按钮和目标映射为策略动作。
 * @author 肖嘉威
 * @date 2026/10/25
 */
object BattlegroundsActions {
    /**
     * 在时空扭曲酒馆中选择此商品可保留时光标记并离开。
     */
    const val LEAVE_TIMEWARP = "BG34_BlackMarket_Skip"

    /**
     * 从玩家实体的标签读取当前可用时光标记；总额未知时返回 null。
     */
    fun chronum(tags: Map<String, String>): Int? {
        val total = (tags["BACON_ALT_TAVERN_COIN"] ?: tags["4443"])?.toIntOrNull() ?: return null
        val used = tags["BACON_ALT_TAVERN_COIN_USED"] ?: tags["4444"]
        val spent = if (used == null) 0 else used.toIntOrNull() ?: return null
        return if (spent in 0..total) total - spent else null
    }

    /**
     * 读取时空扭曲候选实体的标记售价；离开免费，其余候选缺失价格时返回 null。
     */
    fun timewarpPrice(cardId: CardId?, tags: Map<String, String>): Int? =
        if (cardId == LEAVE_TIMEWARP) 0
        else (tags["BACON_OVERRIDE_BG_COST"] ?: tags["2437"])?.toIntOrNull()?.takeIf { it >= 0 }

    private const val INTERACTABLE_OBJECT_POWER_KEYWORD = 4089

    /**
     * 判断协议选项是否对应场上随从的发动能力，包括因当前铸币或目标不足而暂时不可用的选项。
     */
    fun isMinionActivationOption(state: GameSnapshot, option: OptionsSnapshot.Option): Boolean =
        option.type == "POWER" && option.subOptions.isEmpty() &&
                (option.powerKeyword == INTERACTABLE_OBJECT_POWER_KEYWORD || logActivationPair(state, option)?.second === option)

    /**
     * 客户端酒馆操作按钮的类型。
     */
    enum class ButtonKindEnum { BUY_MINION, BUY_SPELL, SELL, REFRESH, FREEZE, UPGRADE, DARK_GIFT }

    /**
     * 根据卡牌编号识别酒馆按钮类型；未识别时返回 null。
     */
    fun buttonKind(cardId: CardId?): ButtonKindEnum? = when (cardId) {
        "TB_BaconShop_DragBuy" -> ButtonKindEnum.BUY_MINION
        "TB_BaconShop_DragBuy_Spell" -> ButtonKindEnum.BUY_SPELL
        "TB_BaconShop_DragSell" -> ButtonKindEnum.SELL
        "TB_BaconShop_8p_Reroll_Button" -> ButtonKindEnum.REFRESH
        "TB_BaconShopLockAll_Button" -> ButtonKindEnum.FREEZE
        "TB_BaconShopTechUp02_Button", "TB_BaconShopTechUp03_Button", "TB_BaconShopTechUp04_Button",
        "TB_BaconShopTechUp05_Button", "TB_BaconShopTechUp06_Button", "TB_BaconShopTechUp07_Button" -> ButtonKindEnum.UPGRADE

        "BG36_Button_DarkGift" -> ButtonKindEnum.DARK_GIFT
        else -> null
    }

    /**
     * 根据当前选择请求生成可表达的英雄选择动作。
     */
    fun heroSelections(state: GameSnapshot, playerId: PlayerId): List<GameAction.SelectHero> =
        state.battlegrounds(playerId).heroChoice?.let { choice ->
            choice.offeredEntityIds.filter { state.entities.getValue(it).tags["BACON_LOCKED_MULLIGAN_HERO"] != "1" }
                .map { GameAction.SelectHero(choice.id, it) }
        } ?: emptyList()

    /**
     * 对应 PLAY 块的来源；购买、出售的来源是隐式按钮，目标才是操作的卡牌。
     */
    fun protocolSource(state: GameSnapshot, playerId: PlayerId, action: GameAction): EntityId? = when (action) {
        is GameAction.PlayCard -> action.entityId
        is GameAction.UsePower -> action.entityId
        is GameAction.MoveMinion -> action.entityId
        else -> state.options.options.firstOrNull { action in mapOption(state, playerId, it) }?.entityId
    }

    internal fun moves(state: GameSnapshot, playerId: PlayerId): List<GameAction.MoveMinion> {
        if (state.gameEntity?.tags?.get("ALLOW_MOVE_MINION") != "1") return emptyList()
        val minions = state.player(playerId).minions
        return minions.flatMap { minion ->
            (0 until minions.size).filter {
                it + 1 != minion.zonePosition
            }.map { GameAction.MoveMinion(minion.id, it) }
        }
    }

    // 文本日志省略 PowerKeyword。同一来源有展示、发动和被拒绝的攻击时才能排除歧义。
    internal fun logActivationPair(
        state: GameSnapshot, option: OptionsSnapshot.Option
    ): Pair<OptionsSnapshot.Option, OptionsSnapshot.Option>? {
        if (option.powerKeyword != null) return null
        val powers = state.options.options.filter { it.entityId == option.entityId && it.type == "POWER" }
        if (powers.size != 3 || powers.any { it.powerKeyword != null || it.subOptions.isNotEmpty() }) return null
        val attack = powers.singleOrNull { it.error == "REQ_ATTACKER_CAN_ATTACK" } ?: return null
        val available = powers.filter { it !== attack && it.error == "NONE" }.sortedBy { it.index }
        if (available.size != 2) return null
        val display = available.firstOrNull { it.targets.isEmpty() } ?: return null
        return display to available.first { it !== display }
    }

    internal fun mapOption(state: GameSnapshot, playerId: PlayerId, option: OptionsSnapshot.Option): List<GameAction> {
        if (option.type != "POWER" || option.error != "NONE" || option.subOptions.isNotEmpty()) return emptyList()
        val source = state.entities[option.entityId] ?: return emptyList()
        if (!source.isControlledBy(playerId)) return emptyList()
        val targets = option.targets.filter { it.error == "NONE" }.mapNotNull { state.entities[it.entityId] }
        val kind = buttonKind(source.cardId)
        if (kind != null) {
            if (source.zone != ZoneEnum.PLAY) return emptyList()
            return when (kind) {
                ButtonKindEnum.BUY_MINION, ButtonKindEnum.BUY_SPELL -> {
                    val shopIds = state.battlegrounds(playerId).shop.ids.toSet()
                    targets.filter { it.id in shopIds }.map { GameAction.Buy(it.id) }
                }

                ButtonKindEnum.SELL -> targets.filter {
                    it.cardType == CardTypeEnum.MINION && it.zone == ZoneEnum.PLAY && it.isControlledBy(playerId)
                }.map { GameAction.Sell(it.id) }

                ButtonKindEnum.REFRESH -> listOf(GameAction.Refresh(source.id))
                ButtonKindEnum.FREEZE -> listOf(GameAction.Freeze(source.id))
                ButtonKindEnum.UPGRADE -> listOf(GameAction.UpgradeTavern(source.id))
                ButtonKindEnum.DARK_GIFT -> listOf(GameAction.ActivateTavernButton(source.id))
            }
        }
        val targetIds: List<EntityId?> = if (option.targets.isEmpty()) listOf(null) else targets.map { it.id }
        val canActivateMinion = source.zone == ZoneEnum.PLAY && source.isInteractableObject &&
                TagKey.readInteger(source.tags["INTERACTABLE_OBJECT_COST"] ?: source.tags["4090"]) in 0..state.battlegrounds(playerId).gold &&
                isMinionActivationOption(state, option)
        return targetIds.mapNotNull { target ->
            when {
                source.zone == ZoneEnum.HAND && source.cardType in setOf(
                    CardTypeEnum.MINION,
                    CardTypeEnum.SPELL,
                    CardTypeEnum.BATTLEGROUND_SPELL
                ) ->
                    GameAction.PlayCard(source.id, target, null)

                canActivateMinion || (source.zone == ZoneEnum.PLAY && source.cardType == CardTypeEnum.HERO_POWER) ->
                    GameAction.UsePower(source.id, target)

                else -> null
            }
        }
    }
}
