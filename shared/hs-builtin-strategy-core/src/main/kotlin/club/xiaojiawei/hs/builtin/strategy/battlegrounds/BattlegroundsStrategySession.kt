package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.builtin.strategy.ChoiceStrategySession
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.builtin.util.BuiltinPreferences
import club.xiaojiawei.hs.sdk.*

/**
 * 根据招募偏好和模拟结果选择当前观测允许的酒馆动作。
 * @author 肖嘉威
 * @date 2026/10/25
 */
open class BattlegroundsStrategySession @JvmOverloads constructor(
    private val log: PluginLog,
    protected val isBuff: (String) -> Boolean = { false },
) : ChoiceStrategySession() {
    internal var pivotBuy: GameAction.Buy? = null
    private data class OfferKey(
        val session: String, val epoch: Long, val options: StateVersion?,
        val request: RequestKindEnum, val choiceId: Int?, val candidates: List<Int>
    )

    private var offerKey: OfferKey? = null
    private val rejected = linkedSetOf<GameAction>()
    private val timedOut = mutableSetOf<GameAction>()
    private var closed = false

    override fun beforeDecision(context: DecisionContext): Decision? {
        check(!closed) { "酒馆策略会话已关闭" }
        val view = context.battlegrounds
        if (view.isTimewarpInProgress && context.requestKind == RequestKindEnum.TURN)
            return Decision.Wait("等待时空扭曲酒馆选择")
        if (!view.isBattlegrounds) return Decision.Wait("等待酒馆对局")
        val phase = view.phase
        val shopping = context.requestKind == RequestKindEnum.CHOICE && context.choice.isTimewarpedTavern
        if (phase == BattlegroundsView.PhaseEnum.FINISHED || (phase == BattlegroundsView.PhaseEnum.COMBAT && !shopping) ||
            (phase == BattlegroundsView.PhaseEnum.UNKNOWN && context.requestKind != RequestKindEnum.CHOICE)
        ) return Decision.Wait("等待酒馆招募或选择阶段")
        val state = context.snapshot
        val choice = context.choiceId?.let { state.choice(context.playerId, it) }
        val key = OfferKey(
            state.version.sessionId, state.version.epoch, context.observation.actionVersion,
            context.requestKind, context.choiceId, choice?.offeredEntityIds.orEmpty()
        )
        if (key != offerKey) {
            offerKey = key
            rejected.clear()
            timedOut.clear()
        }
        return null
    }

    override fun onHeroSelection(context: DecisionContext): Decision =
        chooseRanked(context, context.heroSelections.map { context.action(it) })

    override fun onChoice(context: DecisionContext, choice: ChoiceContext): Decision =
        if (choice.isTimewarpedTavern) {
            val card = timewarpPurchase(context, choice, rejected) { choiceScore(context, it) }
            if (card == null) Decision.Wait("等待可购买的时空扭曲选项") else choice.choose(card)
        } else chooseByScore(context, choice)

    override fun onTrinketSelection(context: DecisionContext, choice: ChoiceContext): Decision =
        chooseByScore(context, choice)

    private fun chooseByScore(context: DecisionContext, choice: ChoiceContext): Decision {
        val ranked = choice.candidates.sortedByDescending { choiceScore(context, it) }
        if (choice.minChoices == 0) {
            val selected = if (choice.maxChoices == 0) listOf(choice.choose(emptyList()))
                else ranked.map { choice.choose(it) }
            return selected.firstOrNull { it.action !in rejected } ?: decision(context, null)
        }
        return chooseRanked(context, choice, ranked)
    }

    override fun onTurn(context: DecisionContext): Decision {
//        log.info("剩余时间：${context.remainingTurnTime()}")
        val view = context.battlegrounds
        val available = context.actions.all.filterNot {
            it in rejected || it is GameAction.UsePower && context.entity(it.entityId)?.cardId == DOUBLE_TIME
        }
        val options = turnActions(view, available)
        val actions = options.actions
        val planned = options.priority ?: preferredAction(context, view, actions)
        val pivot = pivotBuy?.takeIf { it in actions && options.priority == null && (planned == null ||
                planned is GameAction.Refresh || planned is GameAction.Buy &&
                context.entity(planned.entityId)?.let { c -> !c.isBaconTripleCandidate && retentionValue(c, view) <= 0 } == true) }
        val preferred = pivot ?: planned ?: return decision(context, null)
        val selected = if (BuiltinPreferences.battlegroundsSimulationEnabled(context.configSnapshot)) {
            RecruitLookahead.choose(context, actions, preferred) { retentionValue(it, view) }
        } else preferred
        context.cancellation.throwIfCancelled()
        return decision(context, TavernMission(context).choose(selected, actions, isBuff) { retentionValue(it, view) })
    }

    private fun preferredAction(
        context: DecisionContext,
        view: BattlegroundsView,
        actions: List<GameAction>
    ): GameAction? {
        val heroPowers = actions.filterIsInstance<GameAction.UsePower>().filter {
            val power = context.entity(it.entityId)
            power?.cardType == CardTypeEnum.HERO_POWER && evaluatedHeroPower(power.cardId, isBuff)
        }
        val planned = recruit(context, view, actions - heroPowers.toSet())
        val selected = if (planned is GameAction.PlayCard) planned else {
            actions.filterIsInstance<GameAction.PlayCard>().mapNotNull { action ->
                val spell =
                    context.entity(action.entityId)?.takeIf { it in view.hand && it.isSpell } ?: return@mapNotNull null
                val target = action.targetEntityId?.let(context::entity)
                val score = invocationScore(spell, target, view)
                    ?: if (target in view.minions) 100 + target!!.attack.coerceIn(0, 20) else 1
                if (score > 0) action to score else null
            }.maxByOrNull { it.second }?.first ?: planned
        }
        if (heroPowers.isNotEmpty()) {
            val evaluator = TavernHeroPower(context, selected) { card -> retentionValue(card, view) }
            evaluator.choose(heroPowers)?.let { return it }
        }
        if (selected is GameAction.PlayCard) {
            val card = context.snapshot.entities.getValue(selected.entityId)
            if (card.cardType == CardTypeEnum.MINION && (card.intTag("BACON_TRIPLED_BASE_MINION_ID3") ?: 0) > 0 &&
                !view.hasDoubleTime()
            ) {
                val maxTier = context.me.entity?.intTag("BACON_MAX_PLAYER_TECH_LEVEL")?.takeIf { it > 0 } ?: 6
                // 奖励在三连随从打出时定级；当前奖励已到上限时无需调整出牌顺序。
                if (view.tavernTier in 1 until (maxTier - 1)) {
                    actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()
                        ?.let { return it }
                }
            }
        }
        return selected
    }


    private fun decision(context: DecisionContext, action: GameAction?): Decision =
        action?.let { context.action(it) } ?: Decision.Wait(
            if (rejected.isEmpty()) "当前没有需要执行的酒馆动作" else "等待新的客户端选项",
            recruitComplete = context.requestKind == RequestKindEnum.TURN && rejected.isEmpty()
        )

    protected open fun choiceScore(context: DecisionContext, entity: EntitySnapshot): Int = strength(entity)

    internal open fun retentionValue(card: EntitySnapshot, view: BattlegroundsView): Int = 0

    internal open fun turnActions(view: BattlegroundsView, actions: List<GameAction>) = RecruitOptions(actions)

    protected open fun recruit(
        context: DecisionContext,
        view: BattlegroundsView,
        actions: List<GameAction>
    ): GameAction? {
        val state = context.snapshot
        val board = view.minions
        val hand = view.hand
        val triples = TavernTriples(view)
        val powers = actions.filterIsInstance<GameAction.UsePower>().filter { action ->
            state.entities.getValue(action.entityId).cardType != CardTypeEnum.MINION ||
                    action.targetEntityId == null ||
                    state.entities[action.targetEntityId]?.isControlledBy(context.playerId) == true
        }

        // 三连购买先于升级和腾位，避免花掉金币或卖掉组成三连的随从。
        triples.bestBuy(actions.filterIsInstance<GameAction.Buy>(), ::strength)?.let { return it }

        // 先打出已有随从和法术，减少手牌堆积；目标排序只表达基础策略偏好。
        val plays = actions.filterIsInstance<GameAction.PlayCard>()
        plays.filter { it.magneticTargetEntityId != null }.maxByOrNull { action ->
            strength(state.entities.getValue(action.entityId)) * 100 +
                    strength(state.entities.getValue(action.magneticTargetEntityId!!))
        }?.let { return it }
        plays.filter { state.entities.getValue(it.entityId).cardType == CardTypeEnum.MINION }.maxByOrNull { action ->
            strength(state.entities.getValue(action.entityId)) * 100 + targetScore(context, action.targetEntityId)
        }?.let { return it }
        commonSpell(context, view, actions)?.let { return it }
        actions.filterIsInstance<GameAction.ActivateTavernButton>().firstOrNull()?.let { return it }
        powers.filter {
            state.entities.getValue(it.entityId).cardType == CardTypeEnum.MINION
        }.maxByOrNull { targetScore(context, it.targetEntityId) }?.let { return it }

        val tier = view.tavernTier
        val turn = view.recruitTurn
        if (board.size >= 2 && tier in 1 until (1 + turn / 2)) {
            actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()?.let { return it }
        }
        // 满场时仅为更强的手牌腾位，避免无目的地反复买卖。
        if (board.size >= 7) {
            val replacement = hand.filter { it.cardType == CardTypeEnum.MINION }.maxOfOrNull(::strength)
            val weakest = actions.filterIsInstance<GameAction.Sell>().minByOrNull {
                strength(state.entities.getValue(it.entityId))
            }
            if (replacement != null && weakest != null && replacement > strength(state.entities.getValue(weakest.entityId))) {
                return weakest
            }
        }
        actions.filterIsInstance<GameAction.Buy>().filter {
            val card = state.entities.getValue(it.entityId)
            board.size + hand.count { item -> item.cardType == CardTypeEnum.MINION } < 7 ||
                    board.any { item -> strength(card) > strength(item) }
        }.maxByOrNull {
            val card = state.entities.getValue(it.entityId)
            strength(card) + if (valuableTriple(card, view)) 1000 * triples.copies(card).coerceAtMost(2) else 0
        }?.let { return it }
        powers.maxByOrNull { targetScore(context, it.targetEntityId) }
            ?.let { return it }
        actions.filterIsInstance<GameAction.UpgradeTavern>().firstOrNull()?.let { return it }
        arrange(board, actions)?.let { return it }
        val matches = view.shop.filter(triples::canAssemble)
        if (matches.isNotEmpty()) return if (matches.any { !it.isFrozen })
            actions.filterIsInstance<GameAction.Freeze>().firstOrNull() else null
        return actions.filterIsInstance<GameAction.Refresh>().firstOrNull()
    }

    /**
     * 按攻击力与剩余生命之和评分。
     */
    private fun strength(entity: EntitySnapshot): Int = entity.attack + entity.health.coerceAtLeast(0)

    protected fun valuableTriple(card: EntitySnapshot, view: BattlegroundsView): Boolean {
        val tier = card.intTag("TECH_LEVEL")?.takeIf { it > 0 } ?: return false
        val tavernTier = view.tavernTier
        return tavernTier > 0 && tier >= tavernTier - 2
    }

    protected fun commonSpell(
        context: DecisionContext,
        view: BattlegroundsView,
        actions: List<GameAction>,
        eligible: (GameAction.PlayCard, EntitySnapshot) -> Boolean = { _, _ -> true }
    ): GameAction.PlayCard? {
        val handLimit = context.me.entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10
        return actions.filterIsInstance<GameAction.PlayCard>().mapNotNull { action ->
            val source = context.snapshot.entities.getValue(action.entityId)
            if (!eligible(action, source)) return@mapNotNull null
            val target = action.targetEntityId?.let(context.snapshot.entities::getValue)
            val score = commonSpellScore(source, target, view, handLimit, isBuff)
            if (score > 0) action to score else null
        }.maxByOrNull { it.second }?.first
    }

    protected fun arrange(
        board: List<EntitySnapshot>,
        actions: List<GameAction>,
        back: (EntitySnapshot) -> Boolean = { false }
    ): GameAction.MoveMinion? {
        val groups = board.map { card ->
            when {
                card.isSilenced -> 2
                card.tags["BACON_RALLY"] == "1" -> 0
                card.isDeathrattle -> 1
                card.isTaunt || card.isAura || back(card) -> 3
                card.compId() in setOf("BG_LOE_077", "BG25_354", "BG26_ICC_901") -> 3
                else -> 2
            }
        }
        val kept = orderedCount(groups)
        if (kept == board.size) return null

        // 每次只跨过逆序随从，并让可留在原位的最长非降子序列增加一张。
        return actions.filterIsInstance<GameAction.MoveMinion>().firstOrNull { move ->
            val from = board.indexOfFirst { it.id == move.entityId }
            val to = move.position
            if (from !in groups.indices || to !in groups.indices || from == to) return@firstOrNull false
            val inverted = if (from < to) (from + 1..to).all { groups[it] < groups[from] }
            else (to until from).all { groups[it] > groups[from] }
            inverted && orderedCount(groups.toMutableList().apply { add(to, removeAt(from)) }) > kept
        }
    }

    private fun orderedCount(groups: List<Int>): Int {
        val lengths = IntArray(groups.size) { 1 }
        for (i in groups.indices) {
            for (j in 0 until i) {
                if (groups[j] <= groups[i]) lengths[i] = maxOf(lengths[i], lengths[j] + 1)
            }
        }
        return lengths.maxOrNull() ?: 0
    }

    private fun targetScore(context: DecisionContext, id: Int?): Int {
        val target = id?.let { context.snapshot.entities[it] } ?: return 0
        return if (target.isControlledBy(context.playerId)) strength(target) else -strength(target)
    }

    override fun onActionFeedback(feedback: ActionFeedback) {
        super.onActionFeedback(feedback)
        when (feedback.status) {
            // 日志在输入前推进时，旧决策的拒绝不能排除新局面中的同一动作。
            ActionFeedback.StatusEnum.REJECTED, ActionFeedback.StatusEnum.UNKNOWN -> if (feedback.observationVersion == feedback.sourceVersion) {
                rejected += feedback.action
            }

            ActionFeedback.StatusEnum.TIMED_OUT -> {
                val action = feedback.action
                if (feedback.observationVersion == feedback.sourceVersion &&
                    (action !is GameAction.Buy && action !is GameAction.UsePower || !timedOut.add(action))) {
                    rejected += action
                }
            }

            ActionFeedback.StatusEnum.CONFIRMED -> {
                rejected.remove(feedback.action)
                timedOut.remove(feedback.action)
            }

            ActionFeedback.StatusEnum.SENT, ActionFeedback.StatusEnum.EXECUTED,
            ActionFeedback.StatusEnum.ACCEPTED_AWAITING_CHOICE -> Unit
        }
    }

    override fun close() {
        closed = true
        rejected.clear()
        timedOut.clear()
    }
}
