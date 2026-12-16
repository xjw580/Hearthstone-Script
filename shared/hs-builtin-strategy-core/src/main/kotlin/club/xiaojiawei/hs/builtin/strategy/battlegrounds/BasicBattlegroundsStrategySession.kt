package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*

/**
 * 基础酒馆策略。
 * @author 肖嘉威
 * @date 2026/11/19 00:12
 */
class BasicBattlegroundsStrategySession internal constructor(
    private val log: PluginLog,
    classifyBuff: (String) -> Boolean,
    private val loadMinionPool: () -> Set<CardId>?,
) : RoutedStrategySession() {
    @JvmOverloads
    constructor(log: PluginLog, spells: SpellClassification = SpellClassification.UNAVAILABLE) :
            this(
                log,
                { id -> spells !== SpellClassification.UNAVAILABLE && spells.classify(id) == SpellTypeEnum.BUFF },
                { null })

    private val classifications = mutableMapOf<String, Boolean>()
    private val isBuff: (String) -> Boolean = { id ->
        classifications.getOrPut(id) {
            try {
                classifyBuff(id)
            } catch (_: java.io.IOException) {
                false
            }
        }
    }
    private val plans =
        listOf(BeetlePlan, GoldenPiratePlan, UltravioletPlan, EternalKnightPlan, SelfDamagePlan, SludgePlan) +
                tribeCompGuides + tavernGrowthGuides + hsReplayCompGuides
    private val requirements = plans.associate { it.route to it.requirements } + mapOf(
        "dragon" to listOf(listOf("BG36_242"), listOf("BG36_241")),
        "gems" to listOf(listOf("BG33_885")),
        "mechs" to listOf(listOf("BG36_853")),
    )
    private var outsidePool = emptyMap<String, List<List<String>>>()
    private var observed = emptyList<String>()
    private var observedEntities = emptySet<EntityId>()
    private var viable = emptySet<String>()
    private val opening = object : BattlegroundsStrategySession(log, isBuff) {
        override fun choiceScore(context: DecisionContext, entity: EntitySnapshot): Int =
            starter(entity, context.battlegrounds) + entity.attack + entity.health.coerceAtLeast(0)

        override fun retentionValue(card: EntitySnapshot, view: BattlegroundsView) = starter(card, view)

        override fun recruit(
            context: DecisionContext,
            view: BattlegroundsView,
            actions: List<GameAction>
        ): GameAction? {
            val selected = super.recruit(context, view, actions)
            if (selected !is GameAction.Buy && selected !is GameAction.Refresh) return selected
            val owned = view.minions + view.hand
            if (selected is GameAction.Buy) {
                val source = context.entity(selected.entityId)
                if (source != null && TavernTriples(view).canAssemble(source)) return selected
            }
            if (owned.count { it.cardType == CardTypeEnum.MINION } >= 7) {
                return actions.filterIsInstance<GameAction.Buy>().filter {
                    starter(context.entity(it.entityId)!!, view) >= 1100
                }.maxByOrNull { starter(context.entity(it.entityId)!!, view) } ?: selected
            }
            return actions.filterIsInstance<GameAction.Buy>()
                .filter { starter(context.entity(it.entityId)!!, view) > 0 }
                .maxByOrNull { starter(context.entity(it.entityId)!!, view) } ?: selected
        }
    }
    private val routes = linkedMapOf(
        "dragon" to SpellDragonStrategySession(log, isBuff),
        "gems" to BloodGemStrategySession(log, isBuff = isBuff),
        "mechs" to BloodGemStrategySession(log, mechanical = true, isBuff = isBuff),
        "murlocs" to VenomMurlocStrategySession(log, isBuff)
    ) + plans.associate { it.route to CompRecruitStrategySession(log, it, isBuff) }
    private var active: String? = null
    private var game: Pair<String, Long>? = null
    private var closed = false

    override fun beforeDecision(context: DecisionContext): Decision {
        check(!closed) { "酒馆策略会话已关闭" }
        val identity = context.snapshot.version.let { it.sessionId to it.epoch }
        if (game != identity) {
            val pool = loadMinionPool()
            if (pool == null) log.warn("普通酒馆卡池未提供，阵容成型条件仅依据本局已观测的组件")
            outsidePool = requirements.mapValues { (_, groups) ->
                groups.filter { group -> pool == null || group.none { it in pool } }
            }
            game = identity
            active = null
        }
        val view = context.battlegrounds
        val cards = view.minions + view.hand + view.shop
        observed = componentIds(cards)
        observedEntities = cards.mapTo(mutableSetOf()) { it.id }
        viable = outsidePool.filterValues { missingComponents(it, observed) == 0 }.keys
        var pivot: GameAction.Buy? = null
        if (view.phase == BattlegroundsView.PhaseEnum.RECRUIT && active in requirements && active !in viable) {
            active = null
        }
        if (view.phase == BattlegroundsView.PhaseEnum.RECRUIT &&
            (context.requestKind == RequestKindEnum.TURN || active == null)
        ) {
            val scores = affinities(view)
            val best = scores.maxByOrNull { it.value }
            val current = scores[active] ?: 0
            val health = view.hero?.let { it.health + it.armor } ?: 30
            val margin = if (health <= 10) 20 else 40
            // 已有体系需要明显更好的替代条件；一次刷新不会令路线来回切换。
            if (best != null && best.value >= 80 && (active == null || current < 50 || best.value >= current + margin)) {
                active = best.key
            } else if (current < 50) active = null
            if (active != null && context.requestKind == RequestKindEnum.TURN) {
                val owned = componentIds(view.minions + view.hand)
                val alternatives = hsReplayCompGuides.filter { it.route in viable && it.route != active && (scores[it.route] ?: 0) < 100 }
                val threshold = (scores[active] ?: 0) + margin
                pivot = context.actions.all.filterIsInstance<GameAction.Buy>().mapNotNull { buy ->
                    val offer = context.entity(buy.entityId) ?: return@mapNotNull null
                    if (offer.cardType != CardTypeEnum.MINION || offer.isSilenced) return@mapNotNull null
                    val withOffer = owned + componentIds(listOf(offer))
                    val score = alternatives.maxOfOrNull { it.affinity(view, withOffer) } ?: 0
                    if (score >= threshold) buy to score else null
                }.maxByOrNull { it.second }?.first
            }
        }
        // 青铜可以用于过渡发育；拿到赤红后才确定法强龙路线。
        val developingDragons =
            "dragon" in viable && (view.minions + view.hand).any { key(it) == "BG36_242" && !it.isSilenced }
        val session = routes[active] ?: if (developingDragons) routes.getValue("dragon") else opening
        session.pivotBuy = pivot
        return session.decide(context)
    }

    private fun affinities(view: BattlegroundsView): Map<String, Int> {
        val owned = view.minions + view.hand
        val ids = owned.filterNot { it.isSilenced }.map(::key).toSet()
        val shop = view.shop.map(::key).toSet()
        val components = componentIds(owned)
        fun assembled(route: String) =
            route in viable && missingComponents(requirements.getValue(route), components) == 0

        fun has(id: String) = id in ids
        fun opportunity(vararg ids: String) = ids.count { it in shop } * 5
        val dragon = if (assembled("dragon")) {
            180 + (if (has("BG36_243")) 55 else 0) +
                    ids.count { it in setOf("BG29_813", "BG36_245", "BG_LOE_077") } * 15 +
                    opportunity("BG36_241", "BG36_243", "BG29_813")
        } else 0
        val gems = if (assembled("gems")) {
            80 + (if (has("BG30_121")) 80 else 0) + (if (has("BG36_370")) 40 else 0) +
                    ids.count { it in setOf("BG28_583", "BG35_883", "BG23_017") } * 15 +
                    opportunity("BG30_121", "BG36_370")
        } else 0
        val mechs = if (assembled("mechs")) {
            80 + (if (has("BG35_883")) 90 else 0) + (if (has("BG26_152")) 40 else 0) +
                    ids.count { it in setOf("BG30_121", "BG36_370", "BG26_ICC_901") } * 15 +
                    opportunity("BG35_883", "BG26_152")
        } else 0
        val fish = view.minions.count(::murloc)
        val handFish = view.hand.filter(::murloc).maxOfOrNull { it.attack + it.health } ?: 0
        fun exchange(card: EntitySnapshot) = card.cardType == CardTypeEnum.MINION && !card.isSilenced &&
                (key(card) in setOf("BG23_318", "BG33_318", "BG34_604", "BGS_131", "TB_BaconUps_251") ||
                        card.tags["VENOMOUS"]?.toIntOrNull()?.let { it > 0 } == true)

        val exchanges = owned.count(::exchange)
        val lowHealth = view.hero?.let { it.health + it.armor <= 15 } == true
        val compScores = plans.filter { it.route in viable }.associate { it.route to it.affinity(view) }
        val survival = lowHealth && view.recruitTurn >= 8 && maxOf(
            dragon,
            gems,
            mechs
        ) == 0 && compScores.values.none { it > 0 } &&
                (exchanges > 0 || view.shop.any(::exchange))
        val murlocs = (if (has("BG33_318") && fish >= 2) 100 + fish.coerceAtMost(4) * 15 else 0) +
                (if (has("BG27_556") && handFish >= 20) 100 else 0) +
                (if (survival) 85 + exchanges * 10 else 0)
        return linkedMapOf("dragon" to dragon, "gems" to gems, "mechs" to mechs, "murlocs" to murlocs) + compScores
    }

    override fun onActionFeedback(feedback: ActionFeedback) {
        opening.onActionFeedback(feedback)
        routes.values.forEach { it.onActionFeedback(feedback) }
    }

    override fun close() {
        closed = true
        classifications.clear()
        opening.close()
        routes.values.forEach { it.close() }
    }

    private fun starter(card: EntitySnapshot, view: BattlegroundsView): Int {
        // 发现候选一次只取得一张，各候选不能相互充当另一张启动组件。
        val candidates =
            if (card.id in observedEntities || card.cardType != CardTypeEnum.MINION || card.isSilenced) viable
            else outsidePool.filterValues { missingComponents(it, observed + componentIds(listOf(card))) == 0 }.keys
        val dedicated = when (key(card)) {
            "BG36_242" -> if ("dragon" in candidates) 1000 else 0
            "BG33_885" -> if ("gems" in candidates) 1000 else 0
            "BG36_853" -> if ("mechs" in candidates) 1000 else 0
            "BG36_240" -> if ("dragon" in candidates) 300 else 0
            "BG23_017", "BG30_123" -> if ("gems" in candidates || "mechs" in candidates) 300 else 0
            else -> 0
        }
        return plans.filter { it.route in candidates }.fold(dedicated) { score, plan ->
            maxOf(score, plan.starter(card, view))
        }
    }

    private fun key(card: EntitySnapshot) = card.cardId.removeSuffix("_G")
    private fun murloc(card: EntitySnapshot) = card.cardType == CardTypeEnum.MINION &&
            (card.cardRace in setOf(CardRaceEnum.MURLOC, CardRaceEnum.ALL) || card.tags["BACON_SUBSET_MURLOC"] == "1" ||
                    key(card) in setOf("BG33_318", "BG36_700", "BG27_556"))
}
