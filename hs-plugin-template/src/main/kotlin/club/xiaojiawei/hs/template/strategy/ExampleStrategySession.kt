package club.xiaojiawei.hs.template.strategy

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*
import java.time.Clock

/**
 * 每次工厂调用创建独立实例；SDK 边界仅传递不可变观测与实体标识。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal class ExampleStrategySession(private val clock: Clock) : RoutedStrategySession(clock) {
    private var closed = false
    private lateinit var configuration: ExampleConfiguration

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "Game session is closed" }
        configuration = ExampleConfiguration.parse(context.configSnapshot)
        if (!configuration.enabled) return Decision.Wait("Example disabled by configuration")
        return null
    }

    override fun onTurn(context: DecisionContext): Decision =
        Decision.Wait("Template: implement a turn policy using verified legal actions")

    override fun onTimeline(context: DecisionContext, choice: ChoiceContext): TimelineChoiceEnum =
        TimelineChoiceEnum.KEEP

    override fun onMulligan(context: DecisionContext, selection: ChoiceView.Preparation.Ready): Decision {
        val replace = ArrayList<EntitySnapshot>()
        for (card in selection.candidates) {
            if (stop(context)) return Decision.Wait("Decision deadline reached")
            val cost = card.cost
            // 仅替换高费牌，不替换幸运币。
            if (cost > configuration.maxKeepCost && !card.isCoin) replace.add(card)
        }
        val selected = replace.take(selection.maxChoices)
        if (selected.size < selection.minChoices) return Decision.Wait("Known replacements do not meet the minimum count")
        return context.action(selection.replace(selected))
    }

    override fun onChoice(context: DecisionContext, selection: ChoiceContext): Decision {
        if (selection.minChoices != 1 || selection.maxChoices != 1)
            return Decision.Wait("Template supports mandatory single-card choices only")
        for (card in selection.candidates) {
            if (stop(context)) return Decision.Wait("Decision deadline reached")
            val id = card.cardId
            if (!card.isIn(ZoneEnum.SETASIDE) || !card.isControlledBy(context.playerId) ||
                id.codePoints().allMatch { Character.isWhitespace(it) } ||
                card.cardType !in setOf(CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.WEAPON, CardTypeEnum.HERO)
            )
                return Decision.Wait("Template only handles identified set-aside cards")
        }
        // 明确的示例策略，不推断发现面板布局或输入坐标。
        return selection.choose(selection.candidates.first())
    }

    private fun stop(context: DecisionContext): Boolean {
        context.cancellation.throwIfCancelled()
        return context.isExpired(clock.instant())
    }

    override fun close() {
        closed = true
    }
}
