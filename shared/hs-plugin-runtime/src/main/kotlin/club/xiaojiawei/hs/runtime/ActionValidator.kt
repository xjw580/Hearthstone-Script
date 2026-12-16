package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.RequestKindEnum
import java.util.Optional

/**
 * 发送边界只检查会话归属及当前协议请求，不重复实现游戏规则或比较整份快照。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object ActionValidator {
    @JvmOverloads
    fun reject(
        context: DecisionContext,
        action: GameAction,
        observation: Observation,
        strictMode: Boolean = false
    ): Optional<String> {
        if (!observation.scopeActive) return Optional.of("动作所属策略会话已结束")
        val state = observation.snapshot
        if (context.observation.playerId != context.playerId)
            return Optional.of("动作观测属于其他玩家")
        sourceRejection(context.snapshot, state, context.playerId, strictMode)?.let { return Optional.of(it) }
        val expected = DecisionRequest(context.requestKind, context.choiceId)
        val actual = DecisionRequest.infer(observation, context.playerId) { reason ->
            return Optional.of("当前协议请求已变化，预期=$expected，无法推断当前请求，$reason")
        }
        if (actual != expected) return Optional.of("当前协议请求已变化，预期=$expected，实际=$actual")
        return when (context.requestKind) {
            RequestKindEnum.HERO_SELECTION -> if (action is GameAction.SelectHero && action.choiceId == context.choiceId &&
                action in BattlegroundsActions.heroSelections(state, context.playerId)
            ) Optional.empty()
            else Optional.of("动作未选择当前可选英雄")

            RequestKindEnum.CHOICE -> {
                if (action !is GameAction.Choose || action.choiceId != context.choiceId)
                    Optional.of("动作未回答当前选择")
                else selection(state, context.playerId, action.choiceId, action.entityIds)
            }

            RequestKindEnum.MULLIGAN -> {
                if (action !is GameAction.Mulligan) Optional.of("动作未回答起手换牌")
                else {
                    val choice =
                        checkNotNull(ChoiceRequestState.active(state, context.playerId)).offer
                    selection(state, context.playerId, choice.id, action.entityIds)
                }
            }

            else -> if (action is GameAction.Concede || action is GameAction.SendEmote ||
                LegalActions.isAuthorized(state, context.playerId, action)
            ) Optional.empty()
            else Optional.of("当前动作列表未包含所请求动作")
        }
    }

    fun sourceRejection(source: GameSnapshot, current: GameSnapshot, player: Int, strictMode: Boolean): String? {
        if (strictMode && source.version.sessionId == current.version.sessionId && source.version.epoch == current.version.epoch &&
            source.version != current.version
        ) return "动作所依据的日志版本已过期"
        return DecisionBoundary.reason(source, current, player)
    }

    private fun selection(state: GameSnapshot, player: Int, choiceId: Int, entities: List<Int>): Optional<String> {
        val choice = requireNotNull(state.choice(player, choiceId)) { "当前选择不存在" }
        if (choice.status != ChoiceStatusEnum.OFFERED || entities.size !in choice.minChoices..choice.maxChoices ||
            !choice.offeredEntityIds.containsAll(entities)
        ) return Optional.of("当前选择未提供所请求候选")
        if (ChoiceView.choice(state, player, choiceId).isTimewarpedTavern) {
            val item = state.entities[entities.single()] ?: return Optional.of("时空扭曲商品尚未解析")
            val price = item.timewarpPrice ?: return Optional.of("时空扭曲商品的售价尚未观测")
            if (price > 0) {
                val balance = state.battlegrounds(player).chronum ?: return Optional.of("时光标记余额尚未观测")
                if (balance < price) return Optional.of("时光标记不足以购买所选商品")
            }
        }
        return Optional.empty()
    }
}
