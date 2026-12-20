package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.BattlegroundsView
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.MinionAbilities
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardCard
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardModelEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardRowEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardSlot
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.HandPoseEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.HandSampleEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.Located
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.SceneEnum
import club.xiaojiawei.hs.common.geometry.LayoutPixel
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.runtime.EntityAnchors
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.visual.PageControls
import kotlin.math.roundToInt

/**
 * 将动作及视觉检测的实体槽位映射到同一份场景投影。
 * @author 肖嘉威
 * @date 2026/12/9 23:02
 */
class ActionLayoutProjection(
    private val locator: GameLayoutLocator,
    private val playerId: Int,
    private val handPose: HandPoseEnum?,
    private val handSample: HandSampleEnum? = null,
    private val raisedTargets: Set<Int> = emptySet(),
) {
    fun entity(
        state: GameSnapshot,
        entity: EntitySnapshot,
        location: ActionSlots.Location,
        placedSource: Int? = null,
    ): Located? {
        return when (location) {
            is ActionSlots.HeroSlot -> if (location.power) {
                val slot = GameActionPlan.heroPowerSlot(state, entity.controllerId, entity.id)
                locator.heroPower(location.friendly, slot, ActionSlots.premium(entity) != 0)
            } else {
                val override = entity.hasTag("BACON_IS_KEL_THUZAD", "1423") ||
                        entity.hasTag("BACON_PLAYER_RESULTS_HERO_OVERRIDE", "1649")
                val cards = if (location.friendly && handPose?.reservesHero == true) {
                    handCards(state, placedSource) ?: return null
                } else emptyList()
                locator.hero(
                    location.friendly, entity.cardId, ActionSlots.premium(entity), override, entity.id in raisedTargets,
                    handPose, cards,
                )
            }

            is ActionSlots.CardSlot -> if (location.row == ActionSlots.RowEnum.HAND) {
                hand(state, entity.id, location, placedSource)
            } else {
                val row = location.row.boardRow() ?: return null
                val model = boardModel(state, entity) ?: return null
                val observed = location.placedBoard
                    ?: if (location.row == ActionSlots.RowEnum.SHOP) state.battlegrounds(playerId).shop
                    else ActionSlots.board(state, playerId, entity.controllerId)
                if (location.placedBoard == null && !ActionSlots.hasPositions(observed)) return null
                if (observed.size != location.count || observed.getOrNull(location.index)?.id != entity.id) return null
                val neighbors = observed.indices.filter { kotlin.math.abs(it - location.index) == 1 }
                    .associateWith { boardModel(state, observed[it], placedSource) ?: return null }
                val capacity = when (location.row) {
                    ActionSlots.RowEnum.SHOP -> 7
                    ActionSlots.RowEnum.FRIENDLY_BOARD -> ActionSlots.boardCapacity(state, playerId, location.count)
                    ActionSlots.RowEnum.RIVAL_BOARD -> {
                        val friendly = ActionSlots.board(state, playerId, playerId).size
                        val held = placedSource?.let(state.entities::get)
                        val reserve = held?.zone == ZoneEnum.HAND && ActionSlots.canPlace(state, held)
                        ActionSlots.boardCapacity(state, playerId, friendly + if (reserve) 1 else 0)
                    }

                    ActionSlots.RowEnum.HAND -> return null
                }
                locator.boardCard(row, location.index, location.count, model, capacity, neighbors)
            }
        }
    }

    fun tavernButton(
        state: GameSnapshot, entity: EntitySnapshot, expected: PageControlRef? = null,
    ): Located? {
        if (entity.cardType != CardTypeEnum.GAME_MODE_BUTTON || entity.zone != ZoneEnum.PLAY ||
            entity.controllerId != playerId || state.battlegrounds(playerId).phase != BattlegroundsView.PhaseEnum.RECRUIT
        ) return null
        val slot = (entity.tags["GAME_MODE_BUTTON_SLOT"] ?: entity.tags["1438"])?.toIntOrNull()
            ?.takeIf { it > 0 } ?: return null
        val control = when (BattlegroundsActions.buttonKind(entity.cardId)) {
            BattlegroundsActions.ButtonKindEnum.REFRESH -> EntityAnchors.refresh
            BattlegroundsActions.ButtonKindEnum.FREEZE -> EntityAnchors.freeze
            BattlegroundsActions.ButtonKindEnum.UPGRADE -> EntityAnchors.upgrade
            BattlegroundsActions.ButtonKindEnum.DARK_GIFT -> EntityAnchors.darkGift
            else -> return null
        }
        if (expected != null && control != expected) return null
        return locator.control(control.id, SceneEnum.BOARD, gameModeSlot = slot)
    }

    fun target(
        action: GameAction,
        state: GameSnapshot,
        id: Int,
        before: GameSnapshot,
    ): Located? {
        val slot = if (before === state) GameActionPlan.target(action, state, playerId, id)
        else GameActionPlan.target(action, before, state, playerId, id)
        val entity = state.entities[id] ?: return null
        val placedSource = (action as? GameAction.PlayCard)?.entityId?.let(state.entities::get)
            ?.takeIf { ActionSlots.canPlace(state, it) }?.id
        return entity(state, entity, slot, placedSource)
    }

    fun requirePoint(
        step: GameActionPlan.Point,
        action: GameAction,
        state: GameSnapshot,
        before: GameSnapshot = state,
    ): PixelPoint = requireInput(step, action, state, before).point

    fun requireInput(
        step: GameActionPlan.Point,
        action: GameAction,
        state: GameSnapshot,
        before: GameSnapshot = state,
    ): ProjectedInput = input(step, action, state, before)
        ?: throw ActionInputRejected("无法从当前布局定位操作步骤：$step")

    private fun input(
        step: GameActionPlan.Point,
        action: GameAction,
        state: GameSnapshot,
        before: GameSnapshot,
    ): ProjectedInput? {
        val candidate = when (step) {
            is GameActionPlan.Source -> {
                val entity = state.entities[step.id] ?: return null
                entity(state, entity, GameActionPlan.entity(state, playerId, step.id))?.input
            }

            is GameActionPlan.Target -> target(action, state, step.id, before)?.input

            is GameActionPlan.Choice -> if (action is GameAction.SelectHero) {
                val current = ActionSlots.heroChoice(state, playerId, action)
                if (current != step.slot) throw ActionInputRejected("酒馆英雄候选位置已变化")
                locator.mulliganHero(current.index, current.count)?.input
            } else choice(state, step.slot)?.input

            is GameActionPlan.Mulligan -> {
                if (action !is GameAction.Mulligan) return null
                val slots = ActionControls.mulligan(action, state, playerId)
                MulliganInput.project(locator, state, slots, step.entityId)?.input
            }

            is GameActionPlan.SubOption -> {
                if (action !is GameAction.PlayCard) return null
                playCardBranch(state, action, step.branch)?.input
            }

            is GameActionPlan.Control -> {
                when {
                    action is GameAction.SelectHero -> locator.mulliganConfirm(heroLobby = true)?.input
                    action is GameAction.SendEmote ->
                        locator.emote(step.ref.id, state.gameType == "GT_BATTLEGROUNDS")?.input

                    step.ref == PageControls.Match.DECK ->
                        locator.deckDrop(state.player(playerId).deck.size)?.input

                    ActionControls.tavernButton(action) != null -> {
                        val source = ActionSources.key(action)?.entityId?.let(state.entities::get) ?: return null
                        tavernButton(state, source, step.ref)?.input
                    }

                    action is GameAction.UsePower -> {
                        val source = state.entities[action.entityId] ?: return null
                        if (source.controllerId != playerId || source.zone != ZoneEnum.PLAY) return null
                        if (step.ref == PageControls.Starship.LAUNCH) {
                            if (!source.isLaunchpad) return null
                            locator.control(step.ref.id, SceneEnum.BOARD)?.input
                        } else {
                            if (source.cardType != CardTypeEnum.HERO_POWER) return null
                            val slot = ActionSlots.HeroSlot(friendly = true, power = true)
                            entity(state, source, slot)?.input
                        }
                    }

                    else -> locator.control(step.ref.id, SceneEnum.BOARD)?.input
                }
            }

            is GameActionPlan.Insertion -> boardPosition(
                state,
                GameActionPlan.placement(state, playerId, step.position)
            )

            is GameActionPlan.BoardPosition -> {
                val board = ActionSlots.board(state, playerId, playerId)
                if (!ActionSlots.hasPositions(board)) return null
                boardPosition(
                    state,
                    ActionSlots.CardSlot(ActionSlots.RowEnum.FRIENDLY_BOARD, step.position, board.size)
                )
            }

            is GameActionPlan.Magnetic -> {
                val placement = ActionSlots.magnetic(state, playerId, step.play, ActionSlots::requirePositions)
                val center = position(state, placement.slot) ?: return null
                val neighbor = placement.neighbourIndex?.let { position(state, placement.slot.copy(index = it)) }
                val x = neighbor?.let { ActionControls.magneticX(center.x, it.x) } ?: center.x
                drop(state, placement.slot, LayoutPixel(x, center.y), magnetic = true)
            }

            is GameActionPlan.Ability -> {
                val source = state.entities[step.source] ?: return null
                if (MinionAbilities.index(state, step.source, step.id) != step.index) return null
                subOption(state, source, step.id, step.index, MinionAbilities.cards(source.cardId).size)?.input
            }

            GameActionPlan.EmptyBoard -> locator.battlefieldInput()
            GameActionPlan.UntargetedSpell -> locator.untargetedSpellInput()
        }
        return candidate?.takeIf {
            it.point.x in locator.viewport.bounds.left until locator.viewport.bounds.right &&
                    it.point.y in locator.viewport.bounds.top until locator.viewport.bounds.bottom
        }?.let(locator.viewport::input)
    }

    /**
     * 按当前报价定位候选，供输入和候选边框采样共用。
     */
    fun choice(state: GameSnapshot, slot: ActionSlots.ChoiceSlot): Located? {
        val view = ChoiceView.choice(state, playerId, slot.choiceId)
        val offer = view.offer ?: throw ActionInputRejected("当前候选请求已结束")
        val shelf = if (view.isTimewarpedTavern) ActionSlots.timewarpShelf(state, offer) else offer.offeredEntityIds
        if (shelf.size != slot.count || shelf.getOrNull(slot.index) != slot.entityId || slot.entityId !in offer.offeredEntityIds) {
            throw ActionInputRejected("当前选择候选位置已变化")
        }
        val card = state.entities[slot.entityId] ?: return null
        if (view.isTimewarpedTavern) {
            val model = boardModel(state, card) ?: return null
            val neighbors = shelf.mapIndexedNotNull { index, id ->
                state.entities[id]?.let { boardModel(state, it) }?.let { index to it }
            }.toMap()
            return locator.boardCard(BoardRowEnum.SECOND_SHOP, slot.index, slot.count, model, neighbors = neighbors)
        }
        val model = ActionSlots.choiceModelOrNull(card, state, view) ?: return null
        return locator.choiceCard(slot.index, slot.count, model, view.source?.cardId)
    }

    private fun playCardBranch(
        state: GameSnapshot, action: GameAction.PlayCard, branch: ActionSlots.SubOptionSlot,
    ): Located? {
        if (ActionSlots.chooseOneSlot(action, state, playerId) != branch) return null
        val selected = state.entities[action.choiceEntityId] ?: return null
        val model = ActionSlots.choiceModelOrNull(selected, state) ?: return null
        return locator.subOptionCard(branch.index, branch.count, model, branch.parentBoardSlot)
    }

    private fun subOption(state: GameSnapshot, source: EntitySnapshot, id: Int, index: Int, count: Int): Located? {
        if (source.isLaunchpad) return null
        val selected = state.entities[id] ?: return null
        val parent = if (source.cardType == CardTypeEnum.MINION && handPose == HandPoseEnum.DESKTOP && count == 2) {
            val row = ActionSlots.board(state, playerId, playerId)
            if (!ActionSlots.hasPositions(row)) return null
            val slot = row.indexOfFirst { it.id == source.id }.takeIf { it >= 0 } ?: return null
            BoardSlot(slot, row.size, ActionSlots.boardCapacity(state, playerId, row.size))
        } else null
        val model = ActionSlots.choiceModelOrNull(selected, state) ?: return null
        return locator.subOptionCard(index, count, model, parent)
    }

    private fun hand(
        state: GameSnapshot,
        entityId: Int,
        slot: ActionSlots.CardSlot,
        removed: Int?,
    ): Located? {
        val pose = handPose ?: return null
        val cards = handCards(state, removed) ?: return null
        if (cards.size != slot.count || cards.getOrNull(slot.index)?.entityId != entityId) return null
        return locator.hand(cards, pose, handSample)[entityId]
    }

    private fun handCards(state: GameSnapshot, removed: Int?): List<GameLayoutLocator.HandCard>? {
        val hand = state.player(playerId).hand
        if (!ActionSlots.hasPositions(hand)) return null
        val cards = hand.filterNot { it.id == removed }
        return cards.map { card ->
            val model = ActionSlots.choiceModelOrNull(card, state) ?: return null
            GameLayoutLocator.HandCard(card.id, model, targetingEffect = card.id in raisedTargets)
        }
    }

    private fun boardPosition(state: GameSnapshot, slot: ActionSlots.CardSlot): ProjectedInput? =
        position(state, slot)?.let { drop(state, slot, it, magnetic = false) }

    private fun drop(
        state: GameSnapshot, slot: ActionSlots.CardSlot, center: LayoutPixel, magnetic: Boolean,
    ): ProjectedInput? {
        val count = maxOf(2, slot.count)
        val left = position(state, slot.copy(index = 0, count = count)) ?: return null
        val right = position(state, slot.copy(index = count - 1, count = count)) ?: return null
        return locator.boardDrop(center.round(), kotlin.math.abs(right.x - left.x) / (count - 1), magnetic)
    }

    private fun position(state: GameSnapshot, slot: ActionSlots.CardSlot): LayoutPixel? =
        slot.row.boardRow()?.let {
            locator.boardPosition(it, slot.index, slot.count, ActionSlots.boardCapacity(state, playerId, slot.count))
        }

    private fun ActionSlots.RowEnum.boardRow(): BoardRowEnum? = when (this) {
        ActionSlots.RowEnum.FRIENDLY_BOARD -> BoardRowEnum.FRIENDLY
        ActionSlots.RowEnum.SHOP, ActionSlots.RowEnum.RIVAL_BOARD -> BoardRowEnum.OPPOSING
        ActionSlots.RowEnum.HAND -> null
    }

    private fun boardModel(state: GameSnapshot, entity: EntitySnapshot, placedSource: Int? = null): BoardCard? {
        if (entity.hasTag("LETTUCE_MERCENARY", "1665")) return null
        val premium = ActionSlots.premium(entity)
        val model = when (entity.cardType) {
            CardTypeEnum.MINION -> BoardModelEnum.minion(premium, ActionSources.tauntFrame(entity))
            CardTypeEnum.LOCATION -> BoardModelEnum.location(premium)
            CardTypeEnum.BATTLEGROUND_SPELL -> BoardModelEnum.SHOP_SPELL
            else -> return null
        }
        val signatureId = entity.cardId.takeIf { premium == 3 || premium == 2 && entity.cardType == CardTypeEnum.LOCATION }
        val tauntStealth = signatureId != null && model.shield != null && (
                entity.isStealth || entity.isImmune || entity.isUntouchable ||
                        entity.controllerId > 0 && state.player(entity.controllerId).opponent?.entity
                            ?.hasTag("IGNORE_TAUNT", "433") == true
                )
        val elite = locator.isElite(entity.cardId) ?: ActionSlots.elite(entity) ?: true
        return BoardCard(model, elite, signatureId, tauntStealth, entity.id in raisedTargets, entity.id == placedSource)
    }

    private fun EntitySnapshot.hasTag(name: String, number: String): Boolean =
        ((tags[name] ?: tags[number])?.toIntOrNull() ?: 0) > 0

    private fun LayoutPixel.round() = PixelPoint(x.roundToInt(), y.roundToInt())
}
