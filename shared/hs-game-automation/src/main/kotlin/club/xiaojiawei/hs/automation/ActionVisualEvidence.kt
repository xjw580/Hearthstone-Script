package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.runtime.ConfirmationOperationEnum
import club.xiaojiawei.hs.runtime.EmoteInput

/**
 * 动作各阶段使用的结果模板标识和证据语义。
 * @author 肖嘉威
 * @date 2026/11/28 22:59
 */
object ActionVisualEvidence {
    const val HERO_SELECTION = "select_hero"
    const val OPPONENT_TURN = "end_turn"
    const val MULLIGAN_SCREEN = "mulligan"
    const val CONCEDE_MENU = "concede_menu"

    fun resultTemplate(operation: ConfirmationOperationEnum): String? = when (operation) {
        ConfirmationOperationEnum.USE_POWER, ConfirmationOperationEnum.USE_LOCATION,
        ConfirmationOperationEnum.CHOOSE, ConfirmationOperationEnum.CHOOSE_TRINKET -> operation.settingsId

        ConfirmationOperationEnum.END_TURN -> OPPONENT_TURN
        ConfirmationOperationEnum.MULLIGAN_READY, ConfirmationOperationEnum.MULLIGAN -> MULLIGAN_SCREEN
        ConfirmationOperationEnum.SELECT_HERO -> HERO_SELECTION
        else -> EmoteInput.RESULT_TEMPLATE.takeIf { operation.isEmote }
    }

    fun powerAnchor(
        operation: ConfirmationOperationEnum, action: GameAction, snapshot: GameSnapshot, playerId: Int,
    ): String? {
        if (operation != ConfirmationOperationEnum.USE_POWER || action !is GameAction.UsePower) return null
        return GameActionPlan.tavernPowerControl(snapshot, playerId, action.entityId).id
    }

    fun confirmsDisappearance(operation: ConfirmationOperationEnum): Boolean =
        operation == ConfirmationOperationEnum.MULLIGAN

    fun usesBaselineMatch(operation: ConfirmationOperationEnum): Boolean =
        operation != ConfirmationOperationEnum.END_TURN
}
