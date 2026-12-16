package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*

/**
 * 赛季流派的启动组件、招募循环与目标选择。
 * @author 肖嘉威
 * @date 2026/11/19 20:41
 */
internal open class GuidePlan(
    name: String,
    val guideId: Int,
    requirements: List<List<String>>,
    private val core: List<String>,
    private val support: List<String> = emptyList(),
    private val cycle: List<String> = emptyList(),
    private val front: List<String> = emptyList(),
    private val back: List<String> = emptyList(),
    private val spells: List<String> = emptyList(),
    private val carriers: List<String> = emptyList(),
    private val powers: Map<String, List<String>> = emptyMap(),
    private val choices: List<String> = emptyList(),
    private val tierPreference: Int = 0,
    private val enablers: List<String> = emptyList(),
    private val developWith: List<List<String>> = emptyList(),
    private val repeatBuys: List<String> = emptyList(),
    private val searchTier: Int = 6,
    private val warbandValue: (EntitySnapshot, BattlegroundsView) -> Int = { _, _ -> 0 },
    private val tactics: (HsReplayRecruit.() -> RecruitOptions)? = null,
    private val commitWith: (List<String>) -> Boolean = { true },
    private val condition: (BattlegroundsView) -> Boolean = { true }
) : RecruitPlan(name, requirements, *(core + support + cycle).distinct().toTypedArray()) {
    override fun targetTier(view: BattlegroundsView): Int {
        if (searchTier == 6) return 6
        val finished = repeatBuys.all { id -> view.minions.any { it.compId() == id && it.isPremiumMinion() && !it.isSilenced } }
        return if (finished) 6 else searchTier
    }

    override fun turnActions(view: BattlegroundsView, actions: List<GameAction>, isBuff: (String) -> Boolean) =
        tactics?.invoke(HsReplayRecruit(view, actions, isBuff)) ?: RecruitOptions(actions)

    override fun affinity(view: BattlegroundsView): Int {
        val ids = componentIds(view.minions + view.hand)
        val committed = affinity(view, ids)
        if (committed > 0 || developWith.isEmpty() || view.recruitTurn !in 1..8 ||
            view.hero?.let { it.health + it.armor <= 15 } == true) return committed
        return if (missingComponents(developWith, ids) == 0) 80 + tierPreference else 0
    }

    fun affinity(view: BattlegroundsView, ids: List<String>): Int {
        if (missingComponents(requirements, ids) != 0 || !condition(view) || !commitWith(ids)) return 0
        return 100 + requirements.size * 20 + core.count { it in ids } * 22 + support.count { it in ids } * 8 + tierPreference
    }

    override fun starter(card: EntitySnapshot, view: BattlegroundsView): Int {
        if (card.isSilenced || card.cardType != CardTypeEnum.MINION) return 0
        val ids = componentIds(view.minions + view.hand)
        val early = if (view.recruitTurn <= 7 && card.compId() in enablers && card.compId() !in ids &&
            view.hero?.let { it.health + it.armor <= 15 } != true) 350 else 0
        val before = missingComponents(requirements, ids)
        val withCard = ids + componentIds(listOf(card))
        if (requirements.none { card.compId() in it }) {
            return if (before == 0 && !commitWith(ids) && commitWith(withCard) && condition(view)) 1100 + tierPreference else early
        }
        val after = missingComponents(requirements, withCard)
        if (after > 0 && view.hero?.let { it.health + it.armor <= 15 } == true && view.recruitTurn >= 8) return 0
        return when {
            after == 0 && !commitWith(ids) && commitWith(withCard) && condition(view) -> 1100 + tierPreference
            after >= before -> 0
            after == 0 && condition(view) && commitWith(withCard) -> 1100 + tierPreference
            after == 0 -> 280
            before < requirements.size -> 550
            card.compId() == requirements.first().first() -> 320
            else -> early
        }
    }

    override fun pick(card: EntitySnapshot, view: BattlegroundsView): Int {
        if (card.compId() in spells) return buySpell(card, view)
        if (guideId in MAGNETIC && card.isMagnetic) return 750
        if (card.isSilenced) return 0
        if (card.compId() in repeatBuys && !view.minions.any { it.compId() == card.compId() && it.isPremiumMinion() })
            return maxOf(800, super.pick(card, view))
        return maxOf(super.pick(card, view), warbandValue(card, view))
    }

    override fun keep(card: EntitySnapshot, view: BattlegroundsView): Int =
        if (card.compId() in cycle && card.compId() !in core) 0 else super.keep(card, view)

    override fun deploy(card: EntitySnapshot, view: BattlegroundsView): Int =
        (if (card.compId() in core) 2000 else 0) + pick(card, view)

    override fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int): Boolean {
        if (card.compId() !in cycle || card.compId() in core || card.isSilenced || !expendable(card, view)) return false
        if (card.compId() == "BG36_206" && (view.shop.any { pick(it, view) >= 600 } ||
                    view.minions.none { it.id != card.id && it.compId() in front })) return false
        val generated = when (card.compId()) {
            "BG36_308", "BG36_100" -> 2
            "BGS_115", "BG36_098" -> 1
            else -> 0
        }
        return view.hand.size + generated * (if (card.isPremiumMinion()) 2 else 1) <= handLimit
    }

    override fun canPlay(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int): Boolean {
        // 觅食者从手牌召唤攻击力最高的鱼人；给招潮者保留一张成长目标。
        if (guideId == 67 && view.field("BG27_556") && card.cardRace == CardRaceEnum.MURLOC &&
            card.compId() !in core && card == view.hand.filter { it.cardRace == CardRaceEnum.MURLOC }
                .maxByOrNull { it.attack }
        ) return false
        val generated = when (card.compId()) {
            "BG27_000", "BG27_002" -> 2
            "BG23_002", "BG33_888", "BG37_514", "BG34_634t", "BGS_020" -> 1
            "BG34_633", "BGS_123", "BG34_170", "BG32_111", "BG32_336", "BG34_682", "BG36_103", "BG35_881" -> 1
            else -> 0
        }
        return view.hand.size - 1 + generated * view.copiesFromBattlecry(card) <= handLimit
    }

    override fun position(card: EntitySnapshot, view: BattlegroundsView): Int {
        val head = front.indexOf(card.compId())
        if (head >= 0) return 20 - head
        val tail = back.indexOf(card.compId())
        return if (tail >= 0) -1 - tail else 0
    }

    override fun beforeSalePosition(card: EntitySnapshot) = card.compId() == "BG36_206"
    override fun validTarget(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView): Boolean {
        if (card.compId() == "BG32_340") return target != null && target in view.minions && !target.isSilenced &&
                (target.compId() in setOf(
                    "BG25_010",
                    "BG34_690",
                    "BG28_309"
                ) || target.tags["REBORN"] == "1" && target.compId() !in core)
        return super.validTarget(card, target, view)
    }

    override fun beforePowerPosition(card: EntitySnapshot) = card.compId() == "BG36_201"
    override fun branch(card: EntitySnapshot?, view: BattlegroundsView): Int {
        val index = choices.indexOf(card?.compId())
        return if (index >= 0) 500 - index * 50 else 0
    }

    override fun magnetTarget(card: EntitySnapshot, target: EntitySnapshot, view: BattlegroundsView): Int {
        val index = carriers.indexOf(target.compId())
        if (guideId !in MAGNETIC || target.isSilenced) return 0
        if (index < 0) return if (target.cardRace == CardRaceEnum.MECHANICAL) 100 else 0
        return 1000 - 100 * index + target.attack.coerceIn(0, 90)
    }

    override fun buySpell(card: EntitySnapshot, view: BattlegroundsView): Int {
        val rank = spells.indexOf(card.compId())
        if (rank < 0 || view.minions.isEmpty()) return 0
        if (card.compId() in CONSUME && view.shop.none { it.cardType == CardTypeEnum.MINION }) return 0
        return 700 - rank * 15
    }

    override fun spell(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int? {
        if (card.compId() !in spells) return super.spell(card, target, view, handLimit)
        val id = card.compId()
        if (id in CONSUME && view.shop.none { it.cardType == CardTypeEnum.MINION }) return 0
        if (id in setOf("BG33_811", "BG33_812", "BG33_813", "BG33_814") &&
            commonSpellScore(card, target, view, handLimit) == 0
        ) return 0
        if (id == "BG28_604" && (target == null || target !in view.minions || target.isSilenced ||
                    target.compId() !in setOf("BG34_690", "BG32_880", "BG25_008", "BG25_010", "BG28_309"))
        ) return 0
        if (target == null) return 300
        if (target !in view.minions) return 0
        val carrier = carriers.indexOf(target.compId())
        return if (carrier >= 0) 900 - carrier * 50 else 200 + target.attack.coerceIn(0, 100)
    }

    override fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int {
        val allowed = powers[card.compId()] ?: return 0
        val source = card.compId()
        if (source == "BG36_506" && view.hand.none { it.isMagnetic || it.compId() in AMPLIFIERS }) return 0
        if (source == "BG36_201") {
            if (target == null || target !in view.shop || pick(target, view) >= 600 ||
                view.minions.none { !it.isSilenced && it.compId() in front }
            ) return 0
            return 300 - (target.attack + target.health).coerceIn(0, 100)
        }
        if (source in DISCARD) {
            val safe = if (target == null) view.hand.isNotEmpty() && view.hand.all { it.compId() in allowed }
            else target in view.hand && target.compId() in allowed
            return if (safe) 350 else 0
        }
        if (target == null) {
            if (allowed.isNotEmpty()) return 0
            if (source in SHOP_POWERS && view.shop.none { it.cardType == CardTypeEnum.MINION }) return 0
            if (source == "BG36_180" && (view.gold < 4 || view.shop.none { it.cardType == CardTypeEnum.MINION })) return 0
            return 300
        }
        val rank = allowed.indexOf(target.compId())
        if (target !in view.minions || target.isSilenced || rank < 0) return 0
        if (source == "BG36_701" && target.compId() in GENERATORS &&
            view.hand.size + view.copiesFromBattlecry(target) * (if (card.isPremiumMinion()) 2 else 1) > handLimit
        ) return 0
        return 600 - 30 * rank
    }

    private companion object {
        val MAGNETIC = setOf(99, 102)
        val AMPLIFIERS = setOf("BG34_170t", "BG34_170t2", "BG34_170t3")
        val CONSUME = setOf("BG28_607", "BG36_880", "BG35_911")
        val DISCARD = setOf("BG36_099", "BG36_300", "BG36_311", "BG36_312")
        val SHOP_POWERS = setOf("BG36_503", "BG36_621")
        val GENERATORS =
            setOf("BGS_123", "BG34_633", "BG34_170", "BG32_111", "BG32_336", "BG34_682", "BG36_103", "BG35_881")
    }
}
