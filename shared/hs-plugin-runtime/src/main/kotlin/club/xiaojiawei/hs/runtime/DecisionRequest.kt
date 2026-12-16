package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.BattlegroundsView
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.LegalActions
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.sdk.RequestKindEnum

/**
 * 从完整观测中保守推导请求类型，不推导本地玩家身份。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal data class DecisionRequest(val kind: RequestKindEnum, val choiceId: Int?) {
    fun kind() = kind
    fun choiceId() = choiceId

    companion object {
        fun infer(observation: Observation?, playerId: Int?): DecisionRequest? {
            if (observation == null || playerId == null) return null
            return infer(observation, playerId) { return null }
        }

        inline fun infer(observation: Observation, playerId: Int, reject: (String) -> Nothing): DecisionRequest {
            val state = observation.snapshot
            if (!observation.decisionReady) reject("决策未就绪，decisionReady=false，step=${state.step}")
            if (state.syncStatus != SyncStatusEnum.SYNCHRONIZED) reject("对局未同步，syncStatus=${state.syncStatus}")
            if (ChoiceRequestState.player(state, playerId) == null) reject("找不到玩家实体，playerId=$playerId")
            if (ChoiceRequestState.offered(state, playerId).isNotEmpty()) {
                val choice = ChoiceRequestState.active(state, playerId, reject)
                return DecisionRequest(
                    choice.kind,
                    if (choice.kind in setOf(
                            RequestKindEnum.CHOICE,
                            RequestKindEnum.HERO_SELECTION
                        )
                    ) choice.offer.id else null
                )
            }
            if (ChoiceRequestState.otherPlayerHasShownGeneral(state, playerId)) reject("对手正在处理选择")
            if (state.gameType == "GT_BATTLEGROUNDS") {
                val phase = state.battlegrounds(playerId).phase
                if (phase != BattlegroundsView.PhaseEnum.RECRUIT) reject("酒馆未处于招募阶段，phase=$phase")
            }
            if (state.currentPlayerId != playerId) reject("未轮到本方，playerId=$playerId，currentPlayerId=${state.currentPlayerId}")
            if (state.step != "MAIN_ACTION") reject("未处于出牌阶段，step=${state.step}")
            if (!LegalActions.hasCurrentOptions(state)) reject("缺少当前可用动作列表")
            val games = state.entities.values.filter { it.name == "GameEntity" || it.cardType == CardTypeEnum.GAME }
            if (games.size != 1) reject("游戏实体数量异常，数量=${games.size}")
            if (state.turn <= 0) reject("回合数无效，turn=${state.turn}")
            return DecisionRequest(RequestKindEnum.TURN, null)
        }
    }
}
