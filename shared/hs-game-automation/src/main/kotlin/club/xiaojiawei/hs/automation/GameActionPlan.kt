package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.common.geometry.DetectionArea
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.HeroPowerSlotEnum
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.ActionInputSequence
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.runtime.EmoteInput
import club.xiaojiawei.hs.runtime.EntityAnchors
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.visual.PageControls

/**
 * 将游戏动作展开为按输入顺序排列的实体、控件和落点。
 * @author 肖嘉威
 * @date 2026/11/29 19:39
 */
object GameActionPlan {
    sealed interface Point
    data class Source(val id: Int) : Point
    data class Target(val id: Int) : Point
    data class Control(val ref: PageControlRef) : Point
    data class Choice(val slot: ActionSlots.ChoiceSlot) : Point
    data class SubOption(val branch: ActionSlots.SubOptionSlot) : Point
    data class Mulligan(val entityId: Int?) : Point
    data class Ability(val source: Int, val id: Int, val index: Int) : Point
    data class Insertion(val position: Int) : Point
    data class BoardPosition(val position: Int) : Point
    data class Magnetic(val play: GameAction.PlayCard) : Point
    data object EmptyBoard : Point
    data object UntargetedSpell : Point

    fun requiresHandPlayLift(action: GameAction): Boolean =
        action is GameAction.PlayCard && action.targetEntityIds.isEmpty()

    fun handPlayPath(source: PixelPoint, destination: PixelPoint, boardCenterY: Int): List<PixelPoint> =
        listOf(PixelPoint(source.x, DetectionArea.handLiftY(source.y, boardCenterY)), destination)

    fun tavernPowerControl(state: GameSnapshot, player: Int, id: Int): PageControlRef =
        when (heroPowerSlot(state, player, id)) {
            HeroPowerSlotEnum.SINGLE -> EntityAnchors.myPower
            HeroPowerSlotEnum.PRIMARY -> EntityAnchors.primaryPower
            HeroPowerSlotEnum.ADDITIONAL -> EntityAnchors.additionalPower
        }

    internal fun heroPowerSlot(state: GameSnapshot, owner: Int, id: Int): HeroPowerSlotEnum {
        val view = state.player(owner)
        val cards = view.inZone(ZoneEnum.PLAY)
        val powers = cards.filter { it.cardType == CardTypeEnum.HERO_POWER }
        val primary = view.heroPower
        val additional = view.additionalHeroPower
        if (powers.size == 1 && primary == null && additional?.id == id) return HeroPowerSlotEnum.ADDITIONAL
        if (powers.size == 1 && primary?.id == id && additional == null) {
            return if (cards.any(::occupiesAdditionalPowerZone)) HeroPowerSlotEnum.PRIMARY else HeroPowerSlotEnum.SINGLE
        }
        if (powers.size != 2 || primary == null || additional == null || primary.id == additional.id)
            throw ActionInputRejected("无法确定英雄技能的位置")
        return when (id) {
            primary.id -> HeroPowerSlotEnum.PRIMARY
            additional.id -> HeroPowerSlotEnum.ADDITIONAL
            else -> throw ActionInputRejected("无法确定英雄技能的位置")
        }
    }

    private fun occupiesAdditionalPowerZone(entity: EntitySnapshot): Boolean {
        fun tag(name: String, key: String) = (entity.tags[name] ?: entity.tags[key])?.toIntOrNull() ?: 0
        val index = tag("ADDITIONAL_HERO_POWER_INDEX", "3919")
        return when (entity.cardType) {
            CardTypeEnum.BATTLEGROUND_QUEST_REWARD -> index == 1 && tag("BACON_IS_HEROPOWER_QUESTREWARD", "2706") != 0
            CardTypeEnum.BATTLEGROUND_TRINKET -> when (tag("TAG_SCRIPT_DATA_NUM_6", "2921")) {
                3 -> index >= 1
                4 -> true
                else -> false
            }
            else -> false
        }
    }

    fun requiresDrag(action: GameAction, state: GameSnapshot, player: Int): Boolean = when (action) {
        is GameAction.Buy, is GameAction.Sell, is GameAction.MoveMinion, is GameAction.Trade, is GameAction.Forge -> true
        is GameAction.Choose -> ChoiceView.choice(state, player, action.choiceId).isTimewarpedTavern
        else -> false
    }

    fun points(action: GameAction, state: GameSnapshot, player: Int): List<Point> {
        val tavern = state.gameType == "GT_BATTLEGROUNDS"
        return when (action) {
            is GameAction.SendEmote -> EmoteInput.controls(action.emote).map { Control(it) }
            is GameAction.Concede -> listOf(Control(PageControls.Match.CONCEDE))
            is GameAction.Choose -> ActionControls.choose(action, state, player)

            is GameAction.UsePower -> power(action, state, player, tavern)
            is GameAction.PlayCard -> play(action, state, player, tavern)
            else -> if (tavern) tavernAction(action, state, player) else standardAction(action, state, player)
        }
    }

    private fun standardAction(action: GameAction, state: GameSnapshot, player: Int): List<Point> = when (action) {
        is GameAction.Trade -> listOf(Source(action.entityId), Control(PageControls.Match.DECK))
        is GameAction.Forge -> listOf(Source(action.entityId), Control(PageControls.Match.DECK))
        is GameAction.EndTurn -> listOf(Control(PageControls.Match.END_TURN))
        is GameAction.Mulligan -> ActionControls.mulligan(action, state, player).filter { it.replace }
            .map { Mulligan(it.entityId) } + Mulligan(null)

        is GameAction.Attack -> {
            require(listOf(action.attackerId, action.targetId).all {
                state.entities[it]?.cardType in setOf(CardTypeEnum.HERO, CardTypeEnum.MINION)
            }) { "攻击来源与目标必须是已知英雄或随从" }
            listOf(Source(action.attackerId), Target(action.targetId))
        }

        else -> error("酒馆动作不能用于普通对局")
    }

    private fun tavernAction(action: GameAction, state: GameSnapshot, player: Int): List<Point> = when (action) {
        is GameAction.SelectHero -> ActionControls.selectHero(action, state, player)
        is GameAction.Buy -> listOf(Source(action.entityId), Control(ActionControls.buyDrop))
        is GameAction.Sell -> listOf(Source(action.entityId), Control(ActionControls.sellDrop))
        is GameAction.MoveMinion -> listOf(Source(action.entityId), BoardPosition(action.position))
        is GameAction.Refresh, is GameAction.Freeze, is GameAction.UpgradeTavern, is GameAction.ActivateTavernButton ->
            listOf(Control(checkNotNull(ActionControls.tavernButton(action))))

        else -> error("酒馆不执行普通攻击、换牌或结束回合动作：$action")
    }

    fun entity(state: GameSnapshot, player: Int, id: Int): ActionSlots.Location {
        val tavern = state.gameType == "GT_BATTLEGROUNDS"
        val card = state.entities.getValue(id)
        if (!tavern && card.zone == ZoneEnum.PLAY && ActionSlots.isBoardCard(card)) {
            requireKnownBoard(state, card.controllerId)
        }
        val location = ActionSlots.entity(state, player, id, ActionSlots::requirePositions)
        when (location) {
            is ActionSlots.CardSlot -> {
                if (tavern) check(location.row != ActionSlots.RowEnum.RIVAL_BOARD) { "酒馆不操作对方战场" }
            }

            is ActionSlots.HeroSlot -> {
                if (tavern) require(location.friendly && !location.power) { "酒馆目标必须是我方英雄" }
                else if (location.power) require(location.friendly)
            }
        }
        return location
    }

    fun placement(state: GameSnapshot, player: Int, position: Int?): ActionSlots.CardSlot {
        if (state.gameType != "GT_BATTLEGROUNDS") requireKnownBoard(state, player)
        return ActionSlots.insertion(state, player, position, ActionSlots::requirePositions)
    }

    data class Targeting(val showHand: Boolean, val reserveHero: Boolean, val raised: Set<Int>)

    fun targeting(
        action: GameAction, before: GameSnapshot, playerId: Int, target: Int, touch: Boolean,
        current: GameSnapshot = before,
    ): Targeting? {
        val (source, branch) = when (action) {
            is GameAction.PlayCard -> action.entityId to action.choiceEntityId
            is GameAction.UsePower -> action.entityId to action.abilityEntityId
            else -> return null
        }
        val selected = current.entities[target] ?: return null
        val origin = before.entities[source] ?: return null
        val interactable = before.gameType == "GT_BATTLEGROUNDS" &&
                ((origin.tags["INTERACTABLE_OBJECT"] ?: origin.tags["4089"])?.toIntOrNull() ?: 0) > 0
        fun hasActor(id: Int) = when (current.entities[id]?.zone) {
            ZoneEnum.HAND, ZoneEnum.PLAY -> true
            else -> false
        }

        // 后续指向由当前选择请求给出。不能混用其他来源或已结束的选择。
        val choice = ActionInputSequence.targetChoice(current, playerId, source, branch, target)
        if (choice != null) {
            val raised = if (touch || interactable) choice.offeredEntityIds.filterTo(mutableSetOf(), ::hasActor)
            else emptySet()
            return Targeting(selected.zone == ZoneEnum.HAND, false, raised)
        }

        // 开始指向后日志可能先移走来源，选项取输入前的包，手牌实体按当前区域核对。
        val options = before.options.options.takeIf { LegalActions.hasCurrentOptions(before) }.orEmpty()
        val targets = options.firstNotNullOfOrNull { option ->
            if (option.type != "POWER" || option.entityId != source || option.error != "NONE") return@firstNotNullOfOrNull null
            val active = if (branch == null) option.targets else option.subOptions
                .singleOrNull { it.entityId == branch && it.error == "NONE" }?.targets.orEmpty()
            if (active.none { it.entityId == target && it.error == "NONE" }) return@firstNotNullOfOrNull null
            option.targets to active
        }
        fun List<OptionsSnapshot.Target>.actors() = mapNotNullTo(mutableSetOf()) { candidate ->
            candidate.entityId?.takeIf { candidate.error == "NONE" && hasActor(it) }
        }
        val main = targets?.first.orEmpty().actors()
        val handTarget = before.entities[branch ?: source]?.canTargetCardsInHand == true &&
                main.any { current.entities[it]?.zone == ZoneEnum.HAND }
        val showHand = selected.zone == ZoneEnum.HAND || handTarget
        val reserveHero = showHand && targets?.second.orEmpty().any { candidate ->
            val entity = current.entities[candidate.entityId]
            candidate.error == "NONE" && entity?.cardType == CardTypeEnum.HERO &&
                    entity.controllerId == playerId && entity.zone == ZoneEnum.PLAY
        }
        // StartBattleCryEffect 使用主选项。触控选择子选项时只抬起当前分支的合法目标。
        val placed = action is GameAction.PlayCard && when (origin.cardType) {
            CardTypeEnum.MINION, CardTypeEnum.LOCATION, CardTypeEnum.BATTLEGROUND_SPELL, CardTypeEnum.BATTLEGROUND_TRINKET -> true
            else -> false
        }
        val raised = when {
            branch != null && touch -> targets?.second.orEmpty().actors()
            interactable || placed && (touch || handTarget) || action is GameAction.UsePower && handTarget -> main
            else -> emptySet()
        }
        return Targeting(showHand, reserveHero, raised)
    }

    fun remainingHandTarget(
        action: GameAction.PlayCard,
        state: GameSnapshot,
        player: Int,
        id: Int
    ): ActionSlots.CardSlot? {
        val source = state.entities.getValue(action.entityId)
        if (source.zone != ZoneEnum.HAND || !ActionSlots.canPlace(state, source)) return null
        return ActionSlots.remainingHand(state, player, source.id, id)
    }

    class TargetUnavailable(message: String) : IllegalStateException(message)

    fun target(
        action: GameAction,
        before: GameSnapshot,
        state: GameSnapshot,
        player: Int,
        id: Int
    ): ActionSlots.Location {
        val source = checkNotNull(ActionSources.key(action)).entityId
        ActionInputSequence.targetRejection(action, before, state, source, id)?.let { throw TargetUnavailable(it) }
        return target(action, state, player, id)
    }

    fun target(action: GameAction, state: GameSnapshot, player: Int, id: Int): ActionSlots.Location {
        if (action !is GameAction.PlayCard) return entity(state, player, id)
        remainingHandTarget(action, state, player, id)?.let { return it }
        val source = state.entities[action.entityId] ?: error("来源实体已消失")
        if (source.zone != ZoneEnum.HAND || !ActionSlots.canPlace(state, source)) return entity(state, player, id)
        val slot = entity(state, player, id)
        return if (slot is ActionSlots.CardSlot && slot.row == ActionSlots.RowEnum.FRIENDLY_BOARD) {
            val board = ActionSlots.board(state, player, player)
            ActionSlots.targetAfterInsertion(board, source, action.position ?: board.size, id)
        } else slot
    }

    private fun requireKnownBoard(state: GameSnapshot, player: Int) {
        val invalid = ActionSlots.unknownBoardEntities(state, player)
        if (invalid.isNotEmpty()) {
            val tags = setOf("CARDTYPE", "ZONE", "ZONE_POSITION", "FAKE_ZONE_POSITION", "CONTROLLER")
            val details = invalid.joinToString { card ->
                "[id=${card.id}, cardId=${card.cardId}, type=${card.cardType}, tags=${card.tags.filterKeys { it in tags }}]"
            }
            throw ActionSlots.BoardLayoutException(
                ActionSlots.BoardRejection(ActionSlots.BoardFailureEnum.UNKNOWN_BOARD_LAYOUT, invalid),
                "未知战场布局，player=$player，version=${state.version}，异常实体=$details"
            )
        }
    }

    private fun play(action: GameAction.PlayCard, state: GameSnapshot, player: Int, tavern: Boolean): List<Point> {
        val source = state.entities.getValue(action.entityId)
        if (action.magneticTargetEntityId != null) return listOf(Source(source.id), Magnetic(action))
        val targets = action.targetEntityIds.map(::Target)
        if (!tavern && source.cardType == CardTypeEnum.WEAPON) return listOf(Source(source.id), EmptyBoard) + targets
        val choice = ActionSlots.chooseOneSlot(action, state, player)?.let(::SubOption)
        val placement = when {
            ActionSlots.canPlace(state, source) ->
                Insertion(action.position ?: ActionSlots.board(state, player, player).size)

            !tavern && source.cardType == CardTypeEnum.SPELL && choice == null && targets.isEmpty() ->
                UntargetedSpell

            tavern || source.cardType in setOf(CardTypeEnum.SPELL, CardTypeEnum.HERO) ->
                EmptyBoard.takeIf { choice != null || targets.isEmpty() }

            else -> error("不支持此卡牌类型的操作布局")
        }
        return listOf(Source(source.id)) + listOfNotNull(placement, choice) + targets
    }

    private fun power(action: GameAction.UsePower, state: GameSnapshot, player: Int, tavern: Boolean): List<Point> {
        val source = state.entities.getValue(action.entityId)
        if (tavern) {
            check(source.controllerId == player && source.zone == ZoneEnum.PLAY) { "发动来源必须在我方场上" }
            check(action.abilityEntityId == null) { "酒馆发动不支持子能力选择" }
            val start = when (source.cardType) {
                CardTypeEnum.HERO_POWER -> {
                    Control(tavernPowerControl(state, player, source.id))
                }

                CardTypeEnum.MINION -> Source(source.id)
                else -> error("酒馆发动来源必须是英雄技能或随从")
            }
            return listOfNotNull(start, action.targetEntityId?.let(::Target))
        }
        if (source.isLaunchpad) {
            check(action.targetEntityId == null && action.abilityEntityId == null) { "星舰发射没有目标或子能力" }
            return listOf(Source(source.id), Control(PageControls.Starship.LAUNCH))
        }
        val ability = action.abilityEntityId?.let { id ->
            val index = MinionAbilities.index(state, source.id, id) ?: throw ActionInputRejected("无法定位当前随从能力")
            Ability(source.id, id, index)
        }
        check(ability != null || source.cardType in setOf(CardTypeEnum.HERO_POWER, CardTypeEnum.LOCATION)) {
            "激活来源必须是英雄技能或地标"
        }
        return listOfNotNull(Source(source.id), ability, action.targetEntityId?.let(::Target))
    }
}
