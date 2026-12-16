package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.RequestKindEnum

/**
 * 选择交互的逻辑可执行条件；协议可见性不代表已经确认屏幕布局。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal data class ChoiceRequestState(val offer: ChoiceSnapshot, val kind: RequestKindEnum) {
    fun offer() = offer
    fun kind() = kind

    companion object {
        fun offered(state: GameSnapshot, playerId: Int): List<ChoiceSnapshot> = state.choices.values.filter {
            it.playerId == playerId && it.status == ChoiceStatusEnum.OFFERED
        }

        fun otherPlayerHasShownGeneral(state: GameSnapshot, playerId: Int) = state.choices.values.any {
            it.playerId != playerId && it.status == ChoiceStatusEnum.OFFERED && it.kind == ChoiceKindEnum.GENERAL &&
                    it.metadata.visibility == ChoiceVisibilityEnum.SHOWN
        }

        fun player(state: GameSnapshot, playerId: Int): EntitySnapshot? = state.player(playerId).entity

        fun active(state: GameSnapshot, playerId: Int): ChoiceRequestState? =
            active(state, playerId) { return null }

        inline fun active(state: GameSnapshot, playerId: Int, reject: (String) -> Nothing): ChoiceRequestState {
            val player = state.player(playerId)
            if (player.entity == null) reject("找不到玩家实体，playerId=$playerId")
            val offers = offered(state, playerId)
            // 未知或隐藏的候选仍参与歧义检查。
            if (offers.size != 1) reject("本方待选请求数量异常，数量=${offers.size}")
            val offer = offers.single()
            val ids = offer.offeredEntityIds
            if (ids.isEmpty()) reject("选择请求没有候选实体，choiceId=${offer.id}")
            if (offer.chosenEntityIds.isNotEmpty()) reject("已有选择结果，chosenEntityIds=${offer.chosenEntityIds}")
            if (offer.maxChoices > ids.size) reject("候选数量不足，数量=${ids.size}，maxChoices=${offer.maxChoices}")
            for (id in ids) {
                if (id !in state.entities) reject("找不到候选实体，entityId=$id")
            }
            val source = offer.sourceEntityId
            if (source != null) {
                if (source !in state.entities) reject("找不到选择来源实体，sourceEntityId=$source")
            } else if (offer.metadata.rawSource != null && offer.metadata.rawSource != "0") {
                reject("选择来源未解析，rawSource=${offer.metadata.rawSource}")
            }
            val visibility = offer.metadata.visibility
            if (offer.kind == ChoiceKindEnum.GENERAL) {
                if (visibility != ChoiceVisibilityEnum.SHOWN) reject("普通选择未展示，visibility=$visibility")
                return ChoiceRequestState(offer, RequestKindEnum.CHOICE)
            }
            val visible = visibility in setOf(ChoiceVisibilityEnum.UNKNOWN, ChoiceVisibilityEnum.SHOWN)
            if (state.gameType == "GT_BATTLEGROUNDS") {
                if (state.battlegrounds(playerId).heroChoice != offer) reject("选英雄请求不匹配，choiceId=${offer.id}")
                if (!visible) reject("选英雄请求不可见，visibility=$visibility")
                return ChoiceRequestState(offer, RequestKindEnum.HERO_SELECTION)
            }
            if (offer.kind != ChoiceKindEnum.MULLIGAN) reject("选择类型不支持，kind=${offer.kind}")
            if (!state.step.contains("MULLIGAN")) reject("未处于换牌阶段，step=${state.step}")
            if (player.mulliganState == "DONE") reject("本方换牌已结束，mulliganState=DONE")
            if (!visible) reject("换牌请求不可见，visibility=$visibility")
            for (id in ids) {
                val card = state.entities.getValue(id)
                if (card.zone != ZoneEnum.HAND) reject("换牌候选不在手牌区，entityId=$id，zone=${card.zone}")
                if (!card.isControlledBy(playerId)) reject("换牌候选不属于本方，entityId=$id，playerId=$playerId，controllerId=${card.controllerId}")
            }
            return ChoiceRequestState(offer, RequestKindEnum.MULLIGAN)
        }
    }
}
