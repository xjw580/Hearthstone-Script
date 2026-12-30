package club.xiaojiawei.hs.builtin.strategy.constructed

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.builtin.util.RadicalPlanner
import club.xiaojiawei.hs.builtin.util.RadicalSettings
import club.xiaojiawei.hs.builtin.util.RadicalTargets
import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.common.util.isTrue
import kotlin.random.Random

/**
 * 以卡牌权重规划出牌和攻击的激进策略。
 * @author 肖嘉威
 * @date 2026/11/6 20:42
 */
class BasicStrategySession(
    private val cards: CardDefinitions = HostServices.none().cards,
    private val random: Random = Random.Default,
    private val spells: SpellClassification = SpellClassification.UNAVAILABLE,
) : ChoiceStrategySession() {
    private val spellTypes = mutableMapOf<String, SpellTypeEnum>()
    private lateinit var settings: RadicalSettings
    private var closed = false
    private var pending: Pair<String, GameAction>? = null
    private var version: StateVersion? = null
    private val completed = mutableSetOf<GameAction>()

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "策略会话已关闭" }
        val previous = version
        if (previous?.sessionId != context.snapshot.version.sessionId || previous.epoch != context.snapshot.version.epoch) pending = null
        (previous != context.snapshot.version).isTrue { completed.clear(); version = context.snapshot.version }
        settings = RadicalSettings.parse(context.configSnapshot)
            .getOrElse { return Decision.Wait("权重配置无效：${it.message}") }
        return null
    }

    override fun onMulligan(context: DecisionContext, ready: ChoiceView.Preparation.Ready): Decision {
        val replace = ready.candidates.filter(settings::replace).take(ready.maxChoices)
        return if (replace.size < ready.minChoices) Decision.Wait("换牌候选数量不足")
        else context.action(ready.replace(replace))
    }

    override fun onChoice(context: DecisionContext, ready: ChoiceContext): Decision =
        if (ready.minChoices == 0) Decision.Wait("等待必选候选")
        else chooseRanked(context, ready, ready.candidates.toList())

    override fun onTurn(context: DecisionContext): Decision =
        if (pending != null) Decision.Wait("等待动作执行反馈") else turn(context, settings)

    private fun turn(context: DecisionContext, settings: RadicalSettings): Decision {
        val entries = context.actions.entries.filter { it.action !in completed }
        if (entries.isEmpty()) return Decision.Wait("等待当前可执行动作")
        val plays = entries.filter { it.action is GameAction.PlayCard }.groupBy { it.source!!.id }
            .mapNotNull { (_, choices) ->
                choices.mapNotNull { it.action as? GameAction.PlayCard }.filter { it.magneticTargetEntityId != null }
                    .maxByOrNull { action ->
                        val target = context.snapshot.entities.getValue(action.magneticTargetEntityId!!)
                        target.attack + target.health.coerceAtLeast(0)
                    } ?: RadicalTargets.select(choices, settings, cards, random, ::classifySpell) as? GameAction.PlayCard
            }
        val playable = plays.map { context.entity(it.entityId)!! }
        val mana = context.me.availableResources
        val slots = ((context.me.maxSlotsPerPlayerOverride.takeIf { it > 0 } ?: 7) - context.me.board.size).coerceAtLeast(0)
        val magnetic = plays.filter { it.magneticTargetEntityId != null }.map { it.entityId }.toSet()
        // 客户端已授权出牌的标价高于可用法力时，实际以残骸、生命等替代资源支付。
        val alternativeCost = plays.map { it.entityId }.filter { id -> context.entity(id)!!.cost > mana }.toSet()
        val plan = RadicalPlanner.hand(playable, mana, slots, settings, magnetic, alternativeCost)
        val coin = playable.firstOrNull { it.isCoin }
        val withCoin = if (coin != null) {
            val unlocked = context.me.hand.filter { card ->
                card.cost == mana + 1 && context.snapshot.options.options.any { option ->
                    option.entityId == card.id && option.type == "POWER" && option.error == "REQ_ENOUGH_MANA" &&
                        option.powerKeyword == 0 && option.subOptions.isEmpty() &&
                        (option.targets.isEmpty() || option.targets.any { it.error == "NONE" })
                }
            }
            RadicalPlanner.hand((playable + unlocked).distinctBy { it.id }, mana + 1, slots, settings, magnetic, alternativeCost)
        } else null
        val attacks = entries.mapNotNull { it.action as? GameAction.Attack }
        val lethal = attacks.firstOrNull { context.entity(it.targetId)?.let { target ->
            target.cardType == CardTypeEnum.HERO && !target.isImmune &&
                context.entity(it.attackerId)!!.attack >= target.health + target.armor
        } == true }
        val location = entries.filter { it.action is GameAction.UsePower && it.source?.cardType == CardTypeEnum.LOCATION }
            .groupBy { it.source!!.id }.values.firstNotNullOfOrNull { RadicalTargets.select(it, settings, cards, random, ::classifySpell) }
        val power = entries.filter { it.action is GameAction.UsePower && it.source?.cardType != CardTypeEnum.LOCATION }
            .groupBy { it.source!!.id }.values.firstNotNullOfOrNull { RadicalTargets.select(it, settings, cards, random, ::classifySpell) }
        val selected = lethal ?: location ?: if (withCoin != null && withCoin.score > plan.score)
            plays.first { it.entityId == coin!!.id }
        else plan.cards.firstOrNull()?.let { card -> plays.first { it.entityId == card.id } } ?:
            RadicalPlanner.attack(context, settings, attacks) ?: power ?:
            entries.firstOrNull { it.action is GameAction.Forge }?.action ?:
            entries.firstOrNull { it.action is GameAction.EndTurn }?.action
        selected ?: return Decision.Wait("当前动作不符合卡牌行为配置")
        context.cancellation.throwIfCancelled()
        pending = context.decisionId to selected
        return context.action(selected, confirmation = ConfirmationOptions(log = true))
    }

    override fun onActionFeedback(feedback: ActionFeedback) {
        super.onActionFeedback(feedback)
        val ownsPending = pending == feedback.decisionId to feedback.action
        if (!ownsPending && feedback.action !is GameAction.Choose) return
        when (feedback.status) {
            ActionFeedback.StatusEnum.SENT, ActionFeedback.StatusEnum.ACCEPTED_AWAITING_CHOICE -> Unit
            ActionFeedback.StatusEnum.EXECUTED, ActionFeedback.StatusEnum.CONFIRMED -> {
                completed += feedback.action
                if (ownsPending) pending = null
            }

            ActionFeedback.StatusEnum.REJECTED, ActionFeedback.StatusEnum.UNKNOWN, ActionFeedback.StatusEnum.TIMED_OUT -> {
                if (feedback.sourceVersion == version && feedback.observationVersion == version) completed += feedback.action
                if (ownsPending) pending = null
            }
        }
    }

    private fun classifySpell(cardId: String): SpellTypeEnum = spellTypes.getOrPut(cardId) {
        spells.classify(cardId)
    }

    override fun close() { closed = true; pending = null; completed.clear(); spellTypes.clear() }
}
