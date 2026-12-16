package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*

/**
 * 酒馆流派的成型条件、组件循环与战斗前站位。
 * @author 肖嘉威
 * @date 2026/11/19 18:55
 */
internal abstract class RecruitPlan(
    val route: String,
    val requirements: List<List<String>>,
    private vararg val priorities: String,
) {
    protected fun hasComponents(view: BattlegroundsView) =
        missingComponents(requirements, componentIds(view.minions + view.hand)) == 0

    abstract fun affinity(view: BattlegroundsView): Int
    open fun targetTier(view: BattlegroundsView) = 6
    open fun turnActions(view: BattlegroundsView, actions: List<GameAction>, isBuff: (String) -> Boolean) = RecruitOptions(actions)
    open fun starter(card: EntitySnapshot, view: BattlegroundsView): Int = 0
    open fun pick(card: EntitySnapshot, view: BattlegroundsView): Int {
        if (card.isSilenced) return 0
        val index = priorities.indexOf(card.compId())
        if (index < 0) return 0
        val duplicate =
            (view.minions + view.hand).any { it.id != card.id && !it.isSilenced && it.compId() == card.compId() }
        return (1000 - index * 50) / (if (duplicate) 2 else 1)
    }

    open fun keep(card: EntitySnapshot, view: BattlegroundsView) = pick(card, view)
    open fun deploy(card: EntitySnapshot, view: BattlegroundsView) = keep(card, view)
    open fun position(card: EntitySnapshot, view: BattlegroundsView) = 0
    open fun canAcquire(card: EntitySnapshot, view: BattlegroundsView) = true
    open fun canPlay(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) = canAcquire(card, view)
    open fun validTarget(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView) =
        target == null || target in view.minions

    open fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) = false
    open fun beforeSalePosition(card: EntitySnapshot) = false
    open fun magnetTarget(card: EntitySnapshot, target: EntitySnapshot, view: BattlegroundsView) = 0
    open fun buySpell(card: EntitySnapshot, view: BattlegroundsView) = 0
    open fun branch(card: EntitySnapshot?, view: BattlegroundsView) = 0
    open fun beforePowerPosition(card: EntitySnapshot) = false
    open fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int) = 0
    open fun spell(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int? = null
    open fun canRefresh(view: BattlegroundsView) = true
    protected fun BattlegroundsView.owns(vararg ids: String) =
        (minions + hand).any { !it.isSilenced && it.compId() in ids }

    protected fun BattlegroundsView.field(vararg ids: String) = minions.any { !it.isSilenced && it.compId() in ids }
    protected fun BattlegroundsView.copiesFromBattlecry(card: EntitySnapshot): Int {
        val brann =
            minions.filter { !it.isSilenced && it.compId() == BRANN }.maxOfOrNull { if (it.isPremiumMinion()) 3 else 2 }
                ?: 1
        return brann * if (card.isPremiumMinion()) 2 else 1
    }

    protected fun expendable(card: EntitySnapshot, view: BattlegroundsView) =
        !card.isSilenced && (view.minions.size >= 6 || view.hand.any { it.cardType == CardTypeEnum.MINION } ||
                view.shop.isNotEmpty() && view.gold == 2)

    companion object {
        const val BRANN = "BG_LOE_077"
    }
}

internal object BeetlePlan : RecruitPlan(
    "beetles", listOf(listOf("BG36_209", "BG31_809")),
    "BG36_209", "BG31_809", "BG26_802", "BG36_204",
    "BG31_801", "BG35_602", "BG31_803", "BG35_604", "BG36_206"
) {
    override fun affinity(view: BattlegroundsView) = if (hasComponents(view))
        90 + (if (view.owns("BG26_802")) 55 else 0) + (if (view.owns("BG36_204")) 35 else 0) else 0

    override fun starter(card: EntitySnapshot, view: BattlegroundsView) =
        if (card.compId() in setOf("BG36_209", "BG31_809")) 1000 else 0

    override fun keep(card: EntitySnapshot, view: BattlegroundsView) =
        if (card.compId() in setOf("BG31_801", "BG36_206")) 0 else super.keep(card, view)

    override fun position(card: EntitySnapshot, view: BattlegroundsView) = when (card.compId()) {
        "BG36_204" -> 5 // 鲨鱼出售时让狮鹫攻击鱼饵，触发进击。
        "BG31_809" -> 4
        "BG31_803", "BG35_604" -> 3
        "BG26_802", "BG36_209", "BG35_602" -> -1
        else -> 0
    }

    override fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) =
        card.compId() == "BG36_206" && !card.isSilenced && view.field("BG36_204") && view.hand.size < handLimit &&
                view.shop.none { pick(it, view) >= 600 } ||
                card.compId() == "BG31_801" && expendable(card, view)

    override fun beforeSalePosition(card: EntitySnapshot) = card.compId() == "BG36_206"
}

internal object GoldenPiratePlan : RecruitPlan(
    "goldPirates", listOf(listOf("BG36_523"), listOf("BG33_823"), listOf("BG33_825")),
    "BG36_523", "BG33_823", "BG33_825", "BG36_344",
    "BG26_817", BRANN, "BG36_342", "BG36_520", "BG32_231", "BG36_369"
) {
    override fun affinity(view: BattlegroundsView) = if (hasComponents(view))
        180 + (if (view.owns("BG36_344")) 75 else 0) else 0

    override fun starter(card: EntitySnapshot, view: BattlegroundsView) = when (card.compId()) {
        "BG36_523" -> 450
        "BG33_823", "BG33_825" -> if (view.owns("BG36_523")) 1050 else 0
        else -> 0
    }

    override fun keep(card: EntitySnapshot, view: BattlegroundsView) =
        if (card.compId() in setOf("BG36_520", "BG32_231", "BG36_369")) 0 else super.keep(card, view)

    override fun position(card: EntitySnapshot, view: BattlegroundsView) = if (card.compId() == "BG26_817") 3 else 0
    override fun validTarget(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView) =
        if (card.compId() == "BG32_231" && target != null) target in view.minions && !target.isPremiumMinion() &&
                (target.compId() == "BG36_369" || !view.field("BG36_369") && target.compId() == "BG26_817")
        else super.validTarget(card, target, view)

    override fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) =
        (card.compId() == "BG36_369" && card.isPremiumMinion() && !card.isSilenced && view.hand.size < handLimit) ||
                (card.compId() in setOf("BG36_520", "BG32_231") && expendable(card, view))

    override fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int) =
        if (card.compId() == "BG36_342" && view.field("BG36_344") && view.hand.size < handLimit &&
            view.gold >= 2 && target == null
        ) 100 else 0

    override fun spell(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int? {
        return when (card.compId()) {
            "BG33_815" -> if (target == null && !card.isSilenced) 500 else 0
            "BG33_814" -> if (commonSpellScore(card, target, view, handLimit) > 0) 200 else 0
            "BG33_811", "BG33_812", "BG33_813" -> if (commonSpellScore(card, target, view, handLimit) > 0) 100 else 0
            else -> super.spell(card, target, view, handLimit)
        }
    }
}

internal object UltravioletPlan : RecruitPlan(
    "ultraviolet", listOf(listOf("BG31_810"), listOf(BRANN)),
    "BG31_810", BRANN, "BG36_701", "BGS_123",
    "BGS_116", "BGS_115", "BG36_352", "BGS_126"
) {
    override fun affinity(view: BattlegroundsView) = if (hasComponents(view))
        180 + (if (view.owns("BG36_701")) 55 else 0) else 0

    override fun starter(card: EntitySnapshot, view: BattlegroundsView) = when (card.compId()) {
        "BG31_810" -> if (view.owns(BRANN)) 1050 else 400
        BRANN -> if (view.owns("BG31_810")) 1050 else 0
        else -> 0
    }

    override fun pick(card: EntitySnapshot, view: BattlegroundsView): Int = super.pick(card, view).let {
        if (it == 0 && card.cardRace == CardRaceEnum.ELEMENTAL && view.field("BG31_810")) 200 else it
    }

    override fun deploy(card: EntitySnapshot, view: BattlegroundsView) =
        if (card.compId() in setOf("BG31_810", BRANN)) 2000 else super.deploy(card, view)

    override fun keep(card: EntitySnapshot, view: BattlegroundsView) = when (card.compId()) {
        "BGS_116", "BGS_115" -> 0
        "BGS_123" -> if (view.field("BG36_701")) super.keep(card, view) else 0
        else -> super.keep(card, view)
    }

    override fun canPlay(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) =
        card.compId() != "BGS_123" || view.hand.size - 1 + view.copiesFromBattlecry(card) <= handLimit

    override fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int {
        if (card.compId() != "BG36_701" || target == null || target !in view.minions || target.isSilenced) return 0
        val generated = view.copiesFromBattlecry(target) * if (card.isPremiumMinion()) 2 else 1
        return when (target.compId()) {
            "BGS_123" -> if (view.hand.size + generated <= handLimit) 300 else 0
            "BGS_116" -> 100
            else -> 0
        }
    }

    override fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) = when (card.compId()) {
        "BGS_115" -> !card.isSilenced && view.hand.size + (if (card.isPremiumMinion()) 2 else 1) <= handLimit
        "BGS_116", "BGS_123" -> keep(card, view) == 0 && expendable(card, view)
        else -> false
    }

    override fun position(card: EntitySnapshot, view: BattlegroundsView) = if (card.compId() == "BGS_126") 2 else 0
}

internal object EternalKnightPlan : RecruitPlan(
    "knights", listOf(listOf("BG25_008"), listOf("BG25_009")),
    "BG25_009", "BG34_403", "BG25_008", "BG36_515",
    "BG36_511", "BG28_309", "BG36_514"
) {
    override fun affinity(view: BattlegroundsView) = if (hasComponents(view))
        160 + (if (view.owns("BG34_403")) 60 else 0) else 0

    override fun starter(card: EntitySnapshot, view: BattlegroundsView) = when {
        card.compId() == "BG25_008" && view.recruitTurn <= 4 -> 500
        card.compId() == "BG25_009" && view.owns("BG25_008") -> 1100
        else -> 0
    }

    override fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int) =
        if (card.compId() == "BG36_511" && target in view.minions && target?.compId() == "BG25_008" &&
            !target.isSilenced
        ) 200 else 0

    override fun position(card: EntitySnapshot, view: BattlegroundsView): Int {
        if (view.field("BG36_515") && card.compId() == "BG36_514") return -3
        return when (card.compId()) {
            "BG25_008", "BG28_309" -> 3
            "BG25_009" -> 2
            "BG34_403", "BG36_515" -> -1
            else -> 0
        }
    }
}

internal object SelfDamagePlan : RecruitPlan(
    "selfDamage",
    listOf(listOf("BG32_873"), listOf("BG26_524", "BGS_004", "BG26_525"), listOf("BG36_733", "BG26_523")),
    "BG32_873", "BG36_733", "BG36_762", "BG35_883",
    "BG26_523", "BG26_524", BRANN, "BG26_525", "BGS_004", "BG26_174"
) {
    override fun affinity(view: BattlegroundsView) = if (hasComponents(view))
        180 + (if (view.owns("BG36_762")) 55 else 0) else 0

    override fun starter(card: EntitySnapshot, view: BattlegroundsView) = when {
        card.compId() == "BG32_873" && view.owns("BG26_524", "BGS_004") -> 1000
        card.compId() in setOf("BG36_733", "BG26_523") && view.owns("BG32_873") -> 950
        else -> 0
    }

    override fun keep(card: EntitySnapshot, view: BattlegroundsView) =
        if (card.compId() == "BG26_525") 0 else super.keep(card, view)

    override fun deploy(card: EntitySnapshot, view: BattlegroundsView) = when (card.compId()) {
        "BG32_873", "BG26_174" -> 3500
        "BG36_733", "BG26_523", BRANN -> 2500
        else -> super.deploy(card, view)
    }

    override fun canPlay(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int): Boolean {
        val protected = view.field("BG32_873", "BG26_174")
        if (card.compId() == "BG26_525") return protected && view.hand.size - 1 + view.copiesFromBattlecry(card) <= handLimit
        return protected || !view.field("BGS_004") || card.compId() in setOf("BG32_873", "BG26_174") ||
                card.cardRace != CardRaceEnum.DEMON
    }

    override fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) =
        card.compId() == "BG26_525" && expendable(card, view)

    override fun canRefresh(view: BattlegroundsView) = !view.field("BG26_524") || view.field("BG32_873", "BG26_174")
    override fun spell(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int? {
        if (card.compId() != "BG28_607") return super.spell(card, target, view, handLimit)
        if (target == null || target !in view.minions || view.shop.none { it.cardType == CardTypeEnum.MINION }) return 0
        return if (target.compId() == "BG36_762" && !target.isSilenced) 2000 else
            if (target.cardRace == CardRaceEnum.DEMON) 500 + target.attack.coerceIn(0, 400) else 0
    }
}

internal object SludgePlan : RecruitPlan(
    "sludge", listOf(listOf("BG36_115"), listOf("BG36_300", "BG36_320")),
    "BG36_115", "BG36_300", "BG36_320", "BG26_ICC_901",
    "BG36_104", "BG32_821", "BG36_312", "BG36_112"
) {
    override fun affinity(view: BattlegroundsView) = if (hasComponents(view))
        160 + (if (view.owns("BG26_ICC_901")) 50 else 0) else 0

    override fun starter(card: EntitySnapshot, view: BattlegroundsView) = when {
        card.compId() == "BG36_115" -> 450
        card.compId() in setOf("BG36_300", "BG36_320") && view.owns("BG36_115") -> 1000
        else -> 0
    }

    override fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int {
        if (card.compId() !in setOf("BG36_300", "BG36_312")) return 0
        val safe = if (target == null) view.hand.isNotEmpty() && view.hand.all { it.compId() == SLUDGE }
        else target in view.hand && target.compId() == SLUDGE
        return if (!safe) 0 else if (card.compId() == "BG36_300") 200 else 100
    }

    override fun spell(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int): Int? {
        if (card.compId() != SLUDGE) return super.spell(card, target, view, handLimit)
        return if (view.hand.size >= handLimit && !view.field("BG36_320") && view.minions.isNotEmpty()) 50 else 0
    }

    override fun position(card: EntitySnapshot, view: BattlegroundsView) = when (card.compId()) {
        "BG36_104" -> 3
        "BG36_115" -> 1 // 回合结束效果按站位顺序结算，先生成腐泥再弃掉。
        "BG36_320" -> -1
        else -> 0
    }

    private const val SLUDGE = "BG36_301t"
}

internal fun componentIds(cards: List<EntitySnapshot>): List<String> = cards
    .filter { !it.isSilenced && it.cardType == CardTypeEnum.MINION }
    .flatMap { card ->
        val id = card.compId()
        if (card.isPremiumMinion()) listOf(id, id) else listOf(id)
    }

internal fun missingComponents(groups: List<List<String>>, ids: List<String>): Int {
    if (groups.isEmpty()) return 0
    val rest = groups.drop(1)
    val alternatives = groups.first().filter { it in ids }
    if (alternatives.isEmpty()) return 1 + missingComponents(rest, ids)
    return alternatives.minOf { missingComponents(rest, ids - it) }
}
