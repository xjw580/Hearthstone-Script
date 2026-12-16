package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.api.ActionCoverage
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import kotlin.math.min

/**
 * 为客户端已授权的动作排序；分数只是偏好，不构成第二套合法性判定。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal object OptionsTurnPolicy {
    fun decide(context: DecisionContext, preferences: BuiltinPreferences): Decision {
        val state = context.snapshot
        val actionView = context.actions
        val coverage = actionView.coverage
        if (actionView.all.isEmpty()) {
            if (coverage.hasReason(ActionCoverage.ReasonEnum.UNKNOWN_POWER_KEYWORD)) return missingMetadata()
            if (coverage.hasUnmappedOptions) return unsupportedShape()
            return Decision.Wait(if (coverage.complete) "OPTIONS_WAIT: complete current packet contains no mapped action"
                else "OPTIONS_WAIT: action view unavailable: ${coverage.issues}")
        }
        var best: GameAction? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (entry in actionView.entries) {
            context.cancellation.throwIfCancelled()
            val action = entry.action
            var score = score(state, action, context.playerId)
            if (action is GameAction.PlayCard || action is GameAction.UsePower) score += preferences.playPriority(checkNotNull(entry.source).cardId)
            if (score > bestScore) { best = action; bestScore = score }
        }
        // 无法映射的特殊操作仍保留诊断，但不能使已授权的结束回合永久等待。
        // 结束回合分数最低，只有没有其他可执行动作时才会被选中。
        return best?.let { Decision.Action(it) } ?: Decision.Wait("OPTIONS_WAIT: no ranked action")
    }

    private fun missingMetadata() = Decision.Wait("OPTIONS_WAIT: missing client action metadata")
    private fun unsupportedShape() = Decision.Wait("OPTIONS_WAIT: an available client option needs an unsupported action shape")

    private fun score(state: GameSnapshot, action: GameAction, player: Int): Double {
        if (action is GameAction.Trade || action is GameAction.Forge) return 10.0
        if (action is GameAction.EndTurn) return -Double.MAX_VALUE
        val source = requireNotNull(state.entities[source(action)])
        if (action is GameAction.Attack) {
            val target = requireNotNull(state.entities[action.targetId])
            val hero = target.cardType == CardTypeEnum.HERO
            val health = remainingHealth(target)
            val attack = source.attack
            if (hero && attack >= health && !target.isImmune) return 100_000.0
            if (hero) return 60.0
            var score = 100.0
            if (attack >= health) score += 50
            val retaliation = target.attack
            val ownHealth = remainingHealth(source)
            if (retaliation >= ownHealth) score -= 20
            return score
        }
        var score = if (action is GameAction.UsePower) 20.0 else 160.0
        score += source.cost * 8.0
        val targetId = when (action) {
            is GameAction.PlayCard -> action.targetEntityId
            is GameAction.UsePower -> action.targetEntityId
            else -> null
        }
        if (targetId != null) {
            val target = requireNotNull(state.entities[targetId])
            val friendly = target.isControlledBy(player)
            if (source.cardId == "HERO_09bp") {
                score += if (friendly) min(2, target.damage) * 20 else -100
            } else {
                score += if (friendly) -30 else 10
            }
        }
        return score
    }

    private fun source(action: GameAction) = when (action) {
        is GameAction.PlayCard -> action.entityId
        is GameAction.Attack -> action.attackerId
        is GameAction.UsePower -> action.entityId
        else -> -1
    }
    private fun remainingHealth(entity: EntitySnapshot): Int = entity.health + entity.armor
}
