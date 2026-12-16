package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.ChoiceKindEnum
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.ChoiceVisibilityEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.runtime.DiscoverChoiceLayout
import club.xiaojiawei.hs.runtime.EntityAnchors
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.visual.PageControls

/**
 * 将日志中的动作候选映射为各布局共用的控件意图。
 * @author 肖嘉威
 * @date 2026/11/28 22:59
 */
object ActionControls {
    const val BETWEEN_INPUTS_MILLIS = 150L

    fun betweenInputsMillis(action: GameAction, stepIndex: Int): Long =
        if (action is GameAction.SelectHero && stepIndex == 1) 1000L else BETWEEN_INPUTS_MILLIS

    val buyDrop = EntityAnchors.myHero
    val sellDrop = EntityAnchors.rivalHero

    inline fun <T : Any> requireCoordinates(region: T?, description: () -> String): T =
        region ?: throw ActionInputRejected("缺少操作坐标，跳过当前动作：${description()}")

    fun magneticX(target: Double, neighbour: Double): Double = target - kotlin.math.abs(target - neighbour) / 2

    internal fun selectHero(
        action: GameAction.SelectHero,
        snapshot: GameSnapshot,
        playerId: Int
    ): List<GameActionPlan.Point> {
        val slot = ActionSlots.heroChoice(snapshot, playerId, action)
        return listOf(
            GameActionPlan.Choice(slot),
            GameActionPlan.Choice(slot),
            GameActionPlan.Control(PageControls.Battlegrounds.CONFIRM_HERO),
        )
    }

    internal fun choose(action: GameAction.Choose, snapshot: GameSnapshot, playerId: Int): List<GameActionPlan.Point> {
        val slots = ActionSlots.selectedChoices(snapshot, playerId, action)
        val view = ChoiceView.choice(snapshot, playerId, action.choiceId)
        if (view.isTimewarpedTavern) {
            return listOf(GameActionPlan.Choice(slots.single()), GameActionPlan.Control(buyDrop))
        }
        val controls = slots.map { slot ->
            val timeline = snapshot.entities.getValue(slot.entityId).timelineChoice
            if (timeline != null) GameActionPlan.Control(ActionSlots.timelineControl(timeline))
            else GameActionPlan.Choice(slot)
        }
        val confirm = when {
            DiscoverChoiceLayout.trinketLayout(view) -> PageControls.Battlegrounds.CONFIRM_TRINKET
            checkNotNull(view.offer).maxChoices > 1 -> PageControls.Choice.CONFIRM
            else -> return controls
        }
        return controls + GameActionPlan.Control(confirm)
    }

    fun tavernButton(action: GameAction): PageControlRef? = when (action) {
        is GameAction.Refresh -> EntityAnchors.refresh
        is GameAction.Freeze -> EntityAnchors.freeze
        is GameAction.UpgradeTavern -> EntityAnchors.upgrade
        is GameAction.ActivateTavernButton -> EntityAnchors.darkGift
        else -> null
    }

    data class MulliganSlot(val entityId: Int, val replace: Boolean)

    fun mulligan(action: GameAction.Mulligan, snapshot: GameSnapshot, playerId: Int): List<MulliganSlot> {
        val offered = snapshot.choices.values.single { it.playerId == playerId && it.status == ChoiceStatusEnum.OFFERED }
        require(offered.kind == ChoiceKindEnum.MULLIGAN && offered.metadata.visibility in
                setOf(ChoiceVisibilityEnum.UNKNOWN, ChoiceVisibilityEnum.SHOWN)) { "当前请求不是可交互的起手换牌" }
        val hand = snapshot.player(playerId).hand
        ActionSlots.requirePositions(hand)
        val cards = hand.filter { it.id in offered.offeredEntityIds }
        require(cards.size == offered.offeredEntityIds.size) { "起手换牌候选不完整" }
        val candidates = cards.filterNot { it.isCoin }
        require(candidates.size in 3..4 && (candidates == cards ||
                cards.size == candidates.size + 1 && cards.last().isCoin)) { "不支持此起手牌布局" }
        require(candidates.map { it.id }.containsAll(action.entityIds)) { "只能替换当前起手候选中的非幸运币卡牌" }
        return candidates.map { card -> MulliganSlot(card.id, card.id in action.entityIds) }
    }
}
