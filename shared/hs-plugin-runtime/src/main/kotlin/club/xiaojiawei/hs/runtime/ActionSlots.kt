package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BannerEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardSlot
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.CardDisplay
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.CardModel
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.ChoiceModelEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.CostGemEnum
import club.xiaojiawei.hs.runtime.visual.PageControls

/**
 * 根据对局快照定位动作对应的控件和实体槽位。
 * @author 肖嘉威
 * @date 2026/11/26 17:22
 */
object ActionSlots {
    private const val BATTLEGROUNDS = "GT_BATTLEGROUNDS"

    enum class RowEnum { HAND, FRIENDLY_BOARD, RIVAL_BOARD, SHOP }

    sealed interface Location

    data class CardSlot(
        val row: RowEnum,
        val index: Int,
        val count: Int,
        val placedBoard: List<EntitySnapshot>? = null,
    ) : Location

    data class HeroSlot(val friendly: Boolean, val power: Boolean) : Location

    data class ChoiceSlot(val index: Int, val count: Int, val entityId: Int, val choiceId: Int)

    data class SubOptionSlot(
        val index: Int, val count: Int, val parentBoardSlot: BoardSlot?, val firstModel: CardModel?,
    )

    fun premium(card: EntitySnapshot): Int = when (val value = card.tags["PREMIUM"] ?: card.tags["12"]) {
        "GOLDEN" -> 1
        "DIAMOND" -> 2
        "SIGNATURE" -> 3
        else -> value?.toIntOrNull() ?: card.premium
    }

    fun elite(card: EntitySnapshot): Boolean? {
        val tags = card.tags
        (tags["ELITE"] ?: tags["114"])?.toIntOrNull()?.let { return it > 0 }
        return when (tags["RARITY"] ?: tags["203"]) {
            "LEGENDARY", "5" -> true
            "COMMON", "FREE", "RARE", "EPIC", "1", "2", "3", "4" -> false
            else -> null
        }
    }

    fun choiceModel(card: EntitySnapshot, state: GameSnapshot, view: ChoiceView? = null): CardModel =
        choiceModelOrNull(card, state, view)
            ?: throw ActionInputRejected("无法确定实体 ${card.id} 的牌面模型：${card.cardType}")

    fun choiceModelOrNull(card: EntitySnapshot, state: GameSnapshot, view: ChoiceView? = null): CardModel? {
        val type = choiceType(card, view) ?: return null
        val signature = when (type) {
            ChoiceModelEnum.GOLDEN_MINION, ChoiceModelEnum.GOLDEN_SPELL, ChoiceModelEnum.GOLDEN_HERO_CARD,
            ChoiceModelEnum.GOLDEN_WEAPON, ChoiceModelEnum.GOLDEN_LOCATION -> premium(card) in 2..3
            else -> false
        }
        val banners = buildSet {
            if (card.hasTag("TRADEABLE", "1720")) add(BannerEnum.TRADEABLE)
            if (card.hasTag("FORGE", "2785")) add(BannerEnum.FORGE)
            if (card.hasTag("PREPARE", "4354")) add(BannerEnum.PREPARE)
            if (card.hasTag("GRIMY_GOONS", "482") || card.hasTag("JADE_LOTUS", "483") ||
                card.hasTag("KABAL", "484") || card.hasTag("ZERG", "3457") ||
                card.hasTag("TERRAN", "3458") || card.hasTag("PROTOSS", "3469")
            ) add(BannerEnum.FACTION)
            if (card.hasTag("COST_BLOOD", "2196") || card.hasTag("COST_FROST", "2197") ||
                card.hasTag("COST_UNHOLY", "2198")
            ) add(BannerEnum.RUNE)
        }
        val classes = (card.tags["MULTIPLE_CLASSES"] ?: card.tags["476"])?.toLongOrNull()?.toInt() ?: 0
        val quest = card.hasTag("QUEST", "462") && card.cardType != CardTypeEnum.BATTLEGROUND_SPELL
        val bgQuest = state.gameType == BATTLEGROUNDS && (quest || card.hasTag("BACON_IS_BOB_QUEST", "2732"))
        val game = state.gameEntity
        val tier = game?.hasTag("TECH_LEVEL_MANA_GEM", "1442") == true
        val spellTier = tier && (card.cardType == CardTypeEnum.SPELL || card.cardType == CardTypeEnum.BATTLEGROUND_SPELL)
        val discover = view != null
        val display = CardDisplay(
            battlegrounds = state.gameType == BATTLEGROUNDS,
            tier = tier && card.cardType == CardTypeEnum.MINION || spellTier && card.hasTag("TECH_LEVEL", "1440"),
            checkSpellTier = spellTier,
            timewarped = card.hasTag("BACON_TIMEWARPED", "4503"),
            discover = discover,
            showCost = discover && card.hasTag("BACON_SHOW_COST_ON_DISCOVER", "3456"),
            duos = state.gameType == "GT_HEARTHSTONE_DUOS_RANDOMS" || state.gameType == "GT_HEARTHSTONE_DUOS_TEAMS",
            trinketChoice = view != null && DiscoverChoiceLayout.trinketLayout(view),
            darkGift = view != null && (view.source?.cardId == "BG36_Button_DarkGift" ||
                    view.candidateSlots.any { it.entity?.darkGiftEntityId != null }),
        )
        return CardModel(
            type, card.cardId, signature, elite(card), costGem(card, game, discover),
            banners, classes.countOneBits() >= 3, bgQuest || card.hasTag("IS_NIGHTMARE_BONUS", "3567"), display,
        )
    }

    private fun EntitySnapshot.hasTag(name: String, number: String): Boolean =
        ((tags[name] ?: tags[number])?.toIntOrNull() ?: 0) > 0

    private fun costGem(card: EntitySnapshot, game: EntitySnapshot?, discover: Boolean): CostGemEnum {
        if (game == null) return CostGemEnum.MANA
        val coin = game.hasTag("COIN_MANA_GEM", "1199")
        if (discover) {
            if (game.hasTag("COIN_MANA_GEM_FOR_CHOICE_CARDS", "1643")) return CostGemEnum.COIN
        } else if (coin) {
            val alternate = card.tags["CARD_ALTERNATE_COST"] ?: card.tags["2837"]
            if (alternate != "HEALTH" && alternate != "1") return CostGemEnum.COIN
        }
        return if (coin) CostGemEnum.NONE else CostGemEnum.MANA
    }

    private fun choiceType(card: EntitySnapshot, view: ChoiceView?): ChoiceModelEnum? {
        val actorType = view?.source?.tags?.let { it["CHOICE_ACTOR_TYPE"] ?: it["1692"] }
        if (actorType == "HERO" || actorType == "2") return ChoiceModelEnum.HERO
        if (card.hasTag("LETTUCE_MERCENARY", "1665")) return null
        val model = when (card.cardType) {
            CardTypeEnum.MINION, CardTypeEnum.BATTLEGROUND_HERO_BUDDY -> ChoiceModelEnum.MINION
            CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL, CardTypeEnum.BATTLEGROUND_QUEST_REWARD ->
                ChoiceModelEnum.SPELL
            CardTypeEnum.WEAPON -> ChoiceModelEnum.WEAPON
            CardTypeEnum.LOCATION -> ChoiceModelEnum.LOCATION
            CardTypeEnum.HERO -> ChoiceModelEnum.HERO_CARD
            CardTypeEnum.HERO_POWER -> ChoiceModelEnum.HERO_POWER
            CardTypeEnum.BATTLEGROUND_ANOMALY -> ChoiceModelEnum.ANOMALY
            CardTypeEnum.BATTLEGROUND_TRINKET -> ChoiceModelEnum.TRINKET
            else -> return null
        }
        return model.withPremium(premium(card))
    }

    /**
     * [neighbourIndex] 为满场时计算半个槽距所用的相邻标定位置。
     */
    data class MagneticPlacement(val slot: CardSlot, val neighbourIndex: Int?)

    class MagneticTargetUnavailable : IllegalStateException("磁力合体目标或站位已改变")

    fun board(state: GameSnapshot, playerId: Int, ownerId: Int): List<EntitySnapshot> =
        if (state.gameType == BATTLEGROUNDS && ownerId == playerId) state.battlegrounds(ownerId).minions
        else state.player(ownerId).board

    fun canPlace(state: GameSnapshot, card: EntitySnapshot): Boolean =
        card.cardType == CardTypeEnum.MINION || card.cardType == CardTypeEnum.LOCATION && state.gameType != BATTLEGROUNDS

    /**
     * ZonePlay 按双方布局行数及对局覆盖值缩放，己方行数包含已预留的落位。
     */
    fun boardCapacity(
        state: GameSnapshot, playerId: Int, friendlyCount: Int = board(state, playerId, playerId).size,
    ): Int {
        val opposingCount = if (state.gameType == BATTLEGROUNDS) state.battlegrounds(playerId).shop.size
        else state.entities.values.count {
            it.zone == ZoneEnum.PLAY && it.controllerId > 0 && it.controllerId != playerId && canPlace(state, it)
        }
        return maxOf(7, state.gameEntity?.maxSlotsPerPlayerOverride ?: 0, friendlyCount, opposingCount)
    }

    fun hasPositions(cards: List<EntitySnapshot>): Boolean =
        cards.indices.all { cards[it].zonePosition == it + 1 }

    enum class BoardFailureEnum { UNKNOWN_BOARD_LAYOUT, INVALID_BOARD_POSITION }

    class BoardRejection(val reason: BoardFailureEnum, cards: List<EntitySnapshot>) {
        private val owner = cards.first().controllerId
        private val positions = cards.map(::position)

        private data class Position(val id: Int, val type: CardTypeEnum, val index: Int)

        private fun position(card: EntitySnapshot) = Position(card.id, card.cardType, card.zonePosition)

        fun stillApplies(state: GameSnapshot): Boolean {
            val cards = when (reason) {
                BoardFailureEnum.UNKNOWN_BOARD_LAYOUT -> unknownBoardEntities(state, owner)
                BoardFailureEnum.INVALID_BOARD_POSITION -> state.player(owner).board
            }
            return cards.map(::position) == positions
        }
    }

    class BoardLayoutException(val rejection: BoardRejection, message: String) : IllegalArgumentException(message)

    fun isBoardCard(card: EntitySnapshot) =
        card.cardType == CardTypeEnum.MINION || card.cardType == CardTypeEnum.LOCATION

    fun unknownBoardEntities(state: GameSnapshot, owner: Int) = state.player(owner).play.filter {
        it.zonePosition > 0 && !isBoardCard(it)
    }

    fun requirePositions(cards: List<EntitySnapshot>) {
        if (hasPositions(cards)) return
        val message = "实体槽位缺失、重复或不连续"
        if (cards.all { it.zone == ZoneEnum.PLAY && isBoardCard(it) }) {
            throw BoardLayoutException(
                BoardRejection(BoardFailureEnum.INVALID_BOARD_POSITION, cards),
                "$message，战场实体=" + cards.joinToString { "${it.id}@${it.zonePosition}" }
            )
        }
        throw IllegalArgumentException(message)
    }

    fun entity(
        state: GameSnapshot,
        playerId: Int,
        entityId: Int,
        checkPositions: (List<EntitySnapshot>) -> Unit,
    ): Location {
        val entity = state.entities.getValue(entityId)
        val owner = entity.controllerId
        require(owner > 0 && "CONTROLLER" in entity.tags) { "缺少实体归属：$entityId" }
        if (state.gameType == BATTLEGROUNDS) {
            val shop = state.battlegrounds(playerId).shop
            val index = shop.indexOfFirst { it.id == entityId }
            if (index >= 0) {
                checkPositions(shop)
                return CardSlot(RowEnum.SHOP, index, shop.size)
            }
        }
        val friendly = owner == playerId
        if (entity.zone == ZoneEnum.HAND && friendly)
            return card(RowEnum.HAND, state.player(playerId).hand, entityId, checkPositions)
        require(entity.zone == ZoneEnum.PLAY) { "实体不在可交互区域：$entityId" }
        return when (entity.cardType) {
            CardTypeEnum.HERO -> HeroSlot(friendly, power = false)
            CardTypeEnum.HERO_POWER -> HeroSlot(friendly, power = true)
            CardTypeEnum.MINION, CardTypeEnum.LOCATION -> card(
                if (friendly) RowEnum.FRIENDLY_BOARD else RowEnum.RIVAL_BOARD,
                board(state, playerId, owner), entityId, checkPositions,
            )

            else -> error("实体类型没有对应的操作区域：${entity.cardType}")
        }
    }

    private fun card(
        row: RowEnum,
        cards: List<EntitySnapshot>,
        entityId: Int,
        checkPositions: (List<EntitySnapshot>) -> Unit,
    ): CardSlot {
        checkPositions(cards)
        val index = cards.indexOfFirst { it.id == entityId }
        require(index >= 0) { "实体已离开对应槽位：$entityId" }
        return CardSlot(row, index, cards.size)
    }

    fun insertion(
        state: GameSnapshot,
        playerId: Int,
        position: Int?,
        checkPositions: (List<EntitySnapshot>) -> Unit,
    ): CardSlot {
        val board = board(state, playerId, playerId)
        checkPositions(board)
        val index = position ?: board.size
        require(index in 0..board.size) { "随从插入位置超出战场槽位" }
        return CardSlot(RowEnum.FRIENDLY_BOARD, index, board.size + 1)
    }

    fun targetAfterInsertion(
        board: List<EntitySnapshot>, source: EntitySnapshot, position: Int, targetId: Int,
    ): CardSlot {
        require(position in 0..board.size) { "随从插入位置超出战场槽位" }
        val placed = board.toMutableList().apply { add(position, source) }
        val index = placed.indexOfFirst { it.id == targetId }
        require(index >= 0) { "目标已离开战场：$targetId" }
        return CardSlot(RowEnum.FRIENDLY_BOARD, index, placed.size, placed)
    }

    fun remainingHand(state: GameSnapshot, playerId: Int, sourceId: Int, targetId: Int): CardSlot? {
        val hand = state.player(playerId).hand
        if (targetId == sourceId || hand.none { it.id == targetId }) return null
        requirePositions(hand)
        val remaining = hand.filterNot { it.id == sourceId }
        return CardSlot(RowEnum.HAND, remaining.indexOfFirst { it.id == targetId }, remaining.size)
    }

    fun magnetic(
        state: GameSnapshot,
        playerId: Int,
        action: GameAction.PlayCard,
        checkPositions: (List<EntitySnapshot>) -> Unit,
    ): MagneticPlacement {
        if (Magnetic.target(state, playerId, action) == null) throw MagneticTargetUnavailable()
        val player = state.player(playerId)
        val board = player.board
        checkPositions(board)
        val index = checkNotNull(action.position)
        val limit = player.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7
        val reserve = LegalActions.hasCurrentOptions(state) && state.options.options.any {
            it.type == "POWER" && it.entityId == action.entityId && it.error == "NONE" &&
                    (it.powerKeyword == null || it.powerKeyword == 0)
        }
        return if (board.size < limit || reserve)
            MagneticPlacement(CardSlot(RowEnum.FRIENDLY_BOARD, index, board.size + 1), null)
        else MagneticPlacement(CardSlot(RowEnum.FRIENDLY_BOARD, index, board.size), if (index > 0) index - 1 else 1)
    }

    fun selectedChoices(state: GameSnapshot, playerId: Int, action: GameAction.Choose): List<ChoiceSlot> {
        val choice = DiscoverChoiceLayout.requireSupported(state, playerId, action.choiceId)
        val selected = action.entityIds
        require(selected.size in choice.minChoices..choice.maxChoices && selected.distinct().size == selected.size) { "所选数量无效" }
        require(choice.offeredEntityIds.containsAll(selected)) { "所选实体不在当前候选牌中" }
        val slots = if (ChoiceView.choice(state, playerId, choice.id).isTimewarpedTavern)
            timewarpShelf(state, choice) else choice.offeredEntityIds
        return selected.map { ChoiceSlot(slots.indexOf(it), slots.size, it, choice.id) }
    }

    fun timewarpShelf(state: GameSnapshot, choice: ChoiceSnapshot): List<Int> {
        // 续购请求只列可支付的商品。沿用同一货架首次报价的顺序，仅移除已经买走的商品。
        val offers = state.choices.values.filter {
            it.playerId == choice.playerId && it.sourceEntityId == choice.sourceEntityId &&
                    it.offeredEntityIds.containsAll(choice.offeredEntityIds)
        }
        val shelf = offers.maxBy { it.offeredEntityIds.size }.offeredEntityIds
        val purchased = offers.flatMap { it.chosenEntityIds }.toSet()
        return shelf.filterNot { it in purchased && it !in choice.offeredEntityIds }
    }

    fun chooseOneSlot(action: GameAction.PlayCard, state: GameSnapshot, playerId: Int): SubOptionSlot? {
        val branch = action.choiceEntityId ?: return null
        val option = state.options.options.single {
            it.entityId == action.entityId && it.subOptions.any { sub -> sub.entityId == branch }
        }
        val index = option.subOptions.single { it.entityId == branch }.index
        val count = option.subOptions.size
        val source = state.entities.getValue(action.entityId)
        val parent = if (source.cardType == CardTypeEnum.MINION && count == 2) {
            val slot = if (source.zone == ZoneEnum.HAND) insertion(state, playerId, action.position, ::requirePositions)
            else entity(state, playerId, source.id, ::requirePositions) as CardSlot
            BoardSlot(slot.index, slot.count, boardCapacity(state, playerId, slot.count))
        } else null
        val first = option.subOptions.singleOrNull { it.index == 0 }?.entityId?.let(state.entities::get)
        return SubOptionSlot(index, count, parent, first?.let { choiceModelOrNull(it, state) })
    }

    fun timelineControl(choice: TimelineChoiceEnum): PageControlRef = PageControls.Choice.TIMELINE[
        when (choice) {
            TimelineChoiceEnum.REWIND -> 0
            TimelineChoiceEnum.KEEP -> 1
        }
    ]

    fun heroChoice(state: GameSnapshot, playerId: Int, action: GameAction.SelectHero): ChoiceSlot {
        val choice = state.battlegrounds(playerId).heroChoice
        require(choice?.id == action.choiceId) { "当前选英雄请求已变化" }
        val candidates = choice.offeredEntityIds
        val index = candidates.indexOf(action.entityId)
        require(index >= 0 && candidates.size in 2..4) { "酒馆英雄候选不完整" }
        require(state.entities.getValue(action.entityId).tags["BACON_LOCKED_MULLIGAN_HERO"] != "1") { "酒馆英雄尚未解锁" }
        return ChoiceSlot(index, candidates.size, action.entityId, choice.id)
    }
}
