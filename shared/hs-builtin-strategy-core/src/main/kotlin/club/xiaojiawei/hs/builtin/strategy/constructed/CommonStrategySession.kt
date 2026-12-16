package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.builtin.util.BuiltinPreferences
import club.xiaojiawei.hs.builtin.util.OptionsTurnPolicy
import club.xiaojiawei.hs.builtin.util.RuleChecks
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.ChoiceContext
import java.time.Clock

/**
 * 有界单步策略；宿主确认动作反馈后才请求下一次决策。
 * @author 肖嘉威
 * @date 2026/10/24
 */
open class CommonStrategySession(clock: Clock = Clock.systemUTC()) : ChoiceStrategySession(clock) {
    private var closed = false
    private lateinit var preferences: BuiltinPreferences

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "Basic strategy session is closed" }
        preferences = BuiltinPreferences.from(context.configSnapshot)
        return null
    }

    override fun onTurn(context: DecisionContext): Decision = OptionsTurnPolicy.decide(context, preferences)

    override fun onMulligan(context: DecisionContext, choice: ChoiceView.Preparation.Ready): Decision = try {
        val keepCost = keepCost(context.configSnapshot)
        val replace = mutableListOf<EntitySnapshot>()
        for (card in choice.candidates) {
            context.cancellation.throwIfCancelled()
            val cost = card.cost
            if (cost > preferences.mulliganKeepCost(card.cardId, keepCost)) replace += card
        }
        replace.sortWith(compareByDescending<EntitySnapshot> { it.cost }.thenBy { it.id })
        val selected = replace.take(choice.maxChoices)
        RuleChecks.require(
            selected.size >= choice.minChoices,
            "known replacements do not satisfy the minimum choice count"
        )
        context.action(choice.replace(selected))
    } catch (failure: RuleChecks.Unsupported) {
        Decision.Wait("MULLIGAN_WAIT: ${failure.message}")
    }

    override fun onChoice(context: DecisionContext, choice: ChoiceContext): Decision = try {
        RuleChecks.require(choice.minChoices > 0, "choice is optional")
        val candidates = mutableListOf<EntitySnapshot>()
        for (card in choice.candidates) {
            context.cancellation.throwIfCancelled()
            RuleChecks.require(card.cardId.isNotBlank(), "choice card identity is unknown")
            RuleChecks.require(card.isIn(ZoneEnum.SETASIDE), "choice is not a set-aside card offer; target selection is unsupported")
            RuleChecks.require(card.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.WEAPON, CardTypeEnum.HERO), "unsupported choice card type")
            candidates += card
        }
        candidates.sortWith(compareBy<EntitySnapshot> { it.cost }.thenBy { it.id })
        chooseRanked(context, choice, candidates)
    } catch (failure: RuleChecks.Unsupported) {
        Decision.Wait("CHOICE_WAIT: ${failure.message}")
    }

    private fun keepCost(config: Map<String, String>): Int =
        (config["mulligan.maxKeepCost"] ?: "2").toInt().also {
            require(it in 0..20) { "mulligan.maxKeepCost must be between 0 and 20" }
        }

    override fun close() { closed = true }
}
