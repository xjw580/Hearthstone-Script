package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.BattlegroundsView
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum

/**
 * HSReplay 第十五赛季酒馆流派的招募与站位。
 * @author 肖嘉威
 * @date 2026/12/3 20:51
 */
private const val HSREPLAY_TIER_S = 18
private const val HSREPLAY_TIER_A = 12
private const val HSREPLAY_TIER_B = 6

private val bounties = listOf("BG33_815", "BG33_814", "BG33_813", "BG33_811", "BG33_812")
private val economyMinions = listOf("BGS_049", "BGS_115", "BG23_002", "BGS_116", "BG36_520", "BGS_115t")
private val targetedSpells = listOf("BG28_897", "BG28_885", "BG36_624", "BG32_337", "BG20_GEM")

internal val hsReplayCompGuides = listOf(
    object : GuidePlan(
        "亡灵·溢出", 6, tierPreference = HSREPLAY_TIER_S,
        requirements = listOf(listOf("BG37_871"), listOf("BG30_129", "BG34_694"), listOf("BG25_354")),
        enablers = listOf("BG37_871", "BG34_694", "BG30_125"),
        developWith = listOf(listOf("BG37_871"), listOf("BG34_694")),
        cycle = listOf("BG32_340"),
        tactics = HsReplayRecruit::overflow,
        core = listOf("BG30_129", "BG37_871", "BG25_354", "BG30_124"),
        support = listOf("BGS_078", "BG34_694", "BG35_883", "BG28_309", "BG30_125"),
        front = listOf("BGS_078", "BG34_694", "BG30_124"),
        back = listOf("BG30_129", "BG25_354"),
        spells = listOf("BG37_900", "BG34_888"),
        carriers = listOf("BG34_694", "BG30_124", "BG30_129"),
        powers = mapOf("BG37_871" to listOf("BG34_694", "BG30_124", "BG30_129"))
    ) {
        override fun pick(card: EntitySnapshot, view: BattlegroundsView): Int {
            val caretaker = view.minions.firstOrNull { it.compId() == "BG37_871" && !it.isSilenced }
            if (caretaker != null && !card.isSilenced && card.compId() == "BG32_340" && caretaker.isReborn) return 1050
            return super.pick(card, view)
        }

        override fun validTarget(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView) =
            if (card.compId() == "BG32_340") target != null && target in view.minions && target.isReborn &&
                    !target.isSilenced && target.compId() == "BG37_871" else super.validTarget(card, target, view)

        override fun position(card: EntitySnapshot, view: BattlegroundsView): Int {
            if (card.compId() == "BGS_078") return 40
            if (card.compId() == "BG34_694") return 35
            val rituals = view.snapshot.entities.values.count { it.cardId == "BG37_900e" && it.attachedEntityId == card.id && it.zone == ZoneEnum.PLAY }
            return if (rituals > 0) 25 + rituals.coerceAtMost(9) else super.position(card, view)
        }
    },
    GuidePlan(
        "恶魔·手速强化酒馆", 76, tierPreference = HSREPLAY_TIER_S,
        requirements = listOf(listOf("BG32_892", "BG31_871"), listOf("BG37_006", "BG33_823")),
        enablers = listOf("BG37_006", "BG33_823"),
        developWith = listOf(listOf("BG37_006")),
        support = listOf("BG37_006", "BG_LOE_077", "BG28_556"),
        cycle = economyMinions,
        repeatBuys = listOf("BGS_049", "BGS_115", "BG23_002"),
        commitWith = { "BG37_006" in it || "BG33_825" in it },
        tactics = HsReplayRecruit::demons,
        carriers = listOf("BG37_006", "BG31_871"),
        core = listOf("BG31_871", "BG32_873", "BG32_892", "BG33_823", "BG33_825"),
        spells = bounties + listOf("BG28_503", "BG28_886", "BG28_810", "BG28_827")
    ),
    object : GuidePlan(
        "鱼人·手速", 110, tierPreference = HSREPLAY_TIER_S,
        requirements = listOf(listOf("BG33_893"), listOf("BG37_022")),
        enablers = listOf("BG37_863", "BG37_022", "BG31_149"),
        developWith = listOf(listOf("BG37_863"), listOf("BG31_149", "BG37_022")),
        support = listOf("BG27_556", "BG31_149", "BG37_863"),
        tactics = HsReplayRecruit::murlocs,
        core = listOf("BG33_893", "BG37_022", "BG_LOE_077"),
        cycle = listOf("BG37_864", "BGS_020", "BGS_115", "BG23_002"),
        spells = listOf("BG28_504", "BG28_827", "BG28_521", "BG32_337", "BG28_168")
    ) {
        override fun canPlay(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int) =
            !(card.compId() == "BG31_149" && card.booleanTag("VENOMOUS") && view.field("BG27_556")) &&
                    super.canPlay(card, view, handLimit)

        override fun validTarget(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView) =
            if (card.compId() == "BG37_864") target != null && target in view.hand &&
                    (target.cardRace == CardRaceEnum.MURLOC || target.compId() == "BG31_149")
            else super.validTarget(card, target, view)

        private fun cycleMinion(card: EntitySnapshot, view: BattlegroundsView) =
            card.cardType == CardTypeEnum.MINION && card.isBattlecry && card.intTag("TECH_LEVEL") in 1..3 &&
                    !(card.compId() == "BG31_149" && (card.isDivineShield || card.booleanTag("VENOMOUS"))) &&
                    !card.isSilenced && view.field("BG33_893") && view.field("BG37_022")

        override fun pick(card: EntitySnapshot, view: BattlegroundsView): Int =
            if (cycleMinion(card, view)) maxOf(300, super.pick(card, view)) else super.pick(card, view)

        override fun keep(card: EntitySnapshot, view: BattlegroundsView): Int =
            if (cycleMinion(card, view)) 0 else super.keep(card, view)

        override fun cashOut(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int): Boolean =
            cycleMinion(card, view) && expendable(card, view) || super.cashOut(card, view, handLimit)

        override fun buySpell(card: EntitySnapshot, view: BattlegroundsView): Int {
            val listed = super.buySpell(card, view)
            return if (listed == 0 && card.cardType == CardTypeEnum.BATTLEGROUND_SPELL &&
                card.intTag("TECH_LEVEL") in 1..3 && view.field("BG33_893")) 400 else listed
        }
    },
    GuidePlan(
        "野兽·戈德林", 12, tierPreference = HSREPLAY_TIER_A,
        requirements = listOf(listOf("BGS_018"), listOf("BGS_078"), listOf("BG25_354")),
        enablers = listOf("BG36_204", "BGS_078"),
        developWith = listOf(listOf("BG36_204"), listOf("BGS_078")),
        support = listOf("BG36_204", "BG19_010", "BG26_800"),
        core = listOf("BGS_018", "BGS_078", "BG25_354", "BG26_802", "BG35_604"),
        front = listOf("BGS_078", "BGS_018", "BG36_204", "BG35_604", "BG19_010", "BG26_800"),
        back = listOf("BG26_802", "BG25_354"),
        spells = listOf("BG28_503"),
        carriers = listOf("BGS_018")
    ),
    GuidePlan(
        "野猪人·回合结束", 106, tierPreference = HSREPLAY_TIER_A,
        requirements = listOf(listOf("BG35_431"), listOf("BG33_885", "BG23_017", "BG26_160", "BG30_123")),
        enablers = listOf("BG33_885", "BG26_160", "BG30_123"),
        developWith = listOf(listOf("BG33_885", "BG26_160"), listOf("BG30_123", "BG35_433")),
        support = listOf("BG23_017", "BG37_034", "BG35_433", "BG33_888", "BG26_160"),
        cycle = listOf("BG30_123", "BG33_888"),
        choices = listOf("BG30_123t"),
        repeatBuys = listOf("BG31_301"),
        tactics = HsReplayRecruit::quilboar,
        core = listOf("BG35_431", "BG33_885", "BG37_312", "BG26_ICC_901", "BG31_301"),
        front = listOf("BG33_885"),
        powers = mapOf("BG37_312" to listOf("BG35_431"), "BG31_301" to listOf("BG35_431")),
        spells = listOf("BG28_503", "BG20_GEM"),
        carriers = listOf("BG35_431")
    ),
    GuidePlan(
        "龙·虚空幼龙", 107, tierPreference = HSREPLAY_TIER_A,
        requirements = listOf(listOf("BG24_003"), listOf("BG31_301", "BG26_ICC_901")),
        enablers = listOf("BG24_003", "BG37_012"),
        developWith = listOf(listOf("BG24_003")),
        support = listOf("BG37_012", "BG28_595", "BG24_500"),
        searchTier = 5,
        repeatBuys = listOf("BG24_003", "BG31_301"),
        warbandValue = ::dragonRecipientValue,
        tactics = { triggerScaling("BG24_003") },
        core = listOf("BG24_003", "BG26_ICC_901", "BG31_301"),
        powers = mapOf("BG31_301" to listOf("BG24_003"))
    ),
    OozePlan,
    // 守门融合怪、巴琳达·斯通赫尔斯、热气球测绘员、布莱恩·铜须
    object : GuidePlan(
        "喝茶流", 98,
        requirements = listOf(listOf("BG36_640"), listOf("BG35_883", "BG_LOE_077", "BG36_104", "BG32_821", "BG37_323")),
        tierPreference = HSREPLAY_TIER_A,
        enablers = listOf("BG37_326", "BG32_821", "BG37_323"),
        developWith = listOf(listOf("BG36_640")),
        tactics = { targetedScaling("BG36_640") },
        warbandValue = ::menagerieRecipientValue,
        core = listOf("BG36_640", "BG35_883", "BG30_121", "BG_LOE_077"),
        support = listOf("BG32_821", "BG37_323", "BG37_326", "BG36_104", "BG36_370", "BG28_633", "BG33_891"),
        cycle = listOf("BG32_111", "BG30_123", "BG27_002", "BG23_002"),
        spells = listOf("BG28_888", "BG20_GEM", "BG28_897", "BG28_885", "BG36_624", "BG32_337", "BG28_503", "BG28_168") + ELEMENTAL_INVOCATIONS,
        carriers = listOf("BG36_640"),
        choices = listOf("BG30_123t2"),
        powers = mapOf("BG36_370" to emptyList())
    ) {
        override fun position(card: EntitySnapshot, view: BattlegroundsView) =
            if (card.compId() == "BG36_640" && card.isReborn && view.hasYshaarj()) 25
            else super.position(card, view)
    },
    GuidePlan(
        "龙·巨龙风暴", 108, tierPreference = HSREPLAY_TIER_B,
        requirements = listOf(listOf("BG37_012"), listOf("BG37_011", "BG31_301")),
        commitWith = { "BG37_011" in it || "BG26_ICC_901" in it },
        enablers = listOf("BG37_012", "BG31_301"),
        developWith = listOf(listOf("BG37_012"), listOf("BG31_301", "BG26_ICC_901")),
        support = listOf("BG28_595"),
        repeatBuys = listOf("BG31_301"),
        tactics = HsReplayRecruit::dragonstorm,
        core = listOf("BG37_011", "BG37_012", "BG32_821", "BG26_ICC_901", "BG31_301"),
        cycle = HsReplayRecruit.chromadrakes.toList(),
        spells = listOf("BG37_311", "BG36_246"),
        powers = mapOf("BG37_011" to emptyList(), "BG31_301" to listOf("BG37_012", "BG32_821"))
    ),
    GuidePlan(
        "海盗·手速悬赏令", 89, tierPreference = HSREPLAY_TIER_B,
        requirements = listOf(listOf("BG33_823"), listOf("BG33_825")),
        enablers = listOf("BG33_823", "BG26_810", "BG37_033"),
        developWith = listOf(listOf("BG33_825"), listOf("BG26_810", "BG37_033")),
        support = listOf("BG37_033", "BG26_810", "BG27_005", "BG26_817"),
        tactics = HsReplayRecruit::pirates,
        core = listOf("BG33_823", "BG33_825", "BG33_826", "BG_LOE_077"),
        cycle = economyMinions,
        repeatBuys = listOf("BGS_049", "BGS_115", "BG23_002"),
        spells = bounties + listOf("BG28_827", "BG28_810")
    ),
    object : GuidePlan(
        "龙·手速火铸唤魔师", 73, tierPreference = HSREPLAY_TIER_B,
        requirements = listOf(listOf("BG32_822"), listOf("BG33_823"), listOf("BG33_825")),
        enablers = listOf("BG33_823", "BG29_813"),
        developWith = listOf(listOf("BG32_822"), listOf("BG29_813")),
        support = listOf("BG24_500", "BG_LOE_077"),
        cycle = economyMinions,
        repeatBuys = listOf("BGS_049", "BGS_115", "BG23_002"),
        tactics = HsReplayRecruit::evoker,
        core = listOf("BG32_822", "BG29_813", "BG33_823", "BG33_825"),
        front = listOf("BG32_822", "BG29_813", "BG24_500"),
        spells = bounties + listOf("BG36_246", "BG28_810")
    ) {
        override fun position(card: EntitySnapshot, view: BattlegroundsView): Int {
            if (!view.field("BG29_813")) return super.position(card, view)
            val evokers = view.minions.filter { it.compId() == "BG32_822" && !it.isSilenced }
                .sortedWith(compareByDescending<EntitySnapshot> { it.isPremiumMinion() }.thenBy { it.id })
            return when (card.id) {
                evokers.firstOrNull()?.id -> 32
                evokers.getOrNull(1)?.id -> 30
                else -> if (card.id == view.minions.filter { it.compId() == "BG29_813" && !it.isSilenced }.minOfOrNull { it.id }) 31
                        else super.position(card, view)
            }
        }
    },
    GuidePlan(
        "全种族·光牙", 111, tierPreference = HSREPLAY_TIER_B,
        requirements = listOf(listOf("BG37_318"), listOf("BG26_ICC_901", "BG31_301")),
        enablers = listOf("BG37_318"),
        developWith = listOf(listOf("BG37_318")),
        support = listOf("BG26_817", "BG37_182"),
        warbandValue = ::menagerieRecipientValue,
        repeatBuys = listOf("BG37_318", "BG31_301"),
        tactics = { triggerScaling("BG37_318") },
        searchTier = 5,
        front = listOf("BG26_817", "BG37_182"),
        core = listOf("BG37_318", "BG26_ICC_901", "BG31_301"),
        powers = mapOf("BG31_301" to listOf("BG37_318"))
    ),
    object : GuidePlan(
        "机械·电涌圣盾", 21, tierPreference = HSREPLAY_TIER_B,
        requirements = listOf(listOf("BG37_173"), listOf("BG37_178")),
        enablers = listOf("BG37_019", "BGS_071", "BG37_178"),
        developWith = listOf(listOf("BG37_019"), listOf("BGS_071", "BG37_182")),
        support = listOf("BG_BOT_911", "BG37_019"),
        tactics = { targetedScaling("BG37_173") },
        warbandValue = { card, _ -> if (card.isDivineShield) 220 else 0 },
        core = listOf("BG37_173", "BG35_883", "BG37_182", "BGS_071", "BG37_178"),
        front = listOf("BGS_071", "BG37_182"),
        back = listOf("BG37_178"),
        spells = targetedSpells + "BG33_817" + ELEMENTAL_INVOCATIONS,
        carriers = listOf("BG37_173")
    ) {
        override fun magnetTarget(card: EntitySnapshot, target: EntitySnapshot, view: BattlegroundsView): Int {
            if (card.compId() != "BG_BOT_911" || target.isSilenced) return 0
            return when (target.compId()) {
                "BG37_182" -> if (!target.isDivineShield) 1000 else 0
                "BGS_071" -> if (!target.isTaunt) 800 else 0
                else -> 0
            }
        }
    }
)

private object OozePlan : GuidePlan(
    "畸变怪·软泥怪", 109, tierPreference = HSREPLAY_TIER_A,
    requirements = listOf(listOf("BG37_514", "BG37_521"), listOf("BG37_052", "BG37_512")),
    enablers = listOf("BG37_521", "BG37_514", "BG37_052"),
    developWith = listOf(listOf("BG37_514")),
    support = listOf("BG37_049", "BG37_510", "BG37_521"),
    tactics = HsReplayRecruit::ooze,
    core = listOf("BG37_514", "BG37_052", "BG37_512", "BG37_051", "BG25_354"),
    front = listOf("BG37_514", "BG37_521", "BG37_051"),
    back = listOf("BG25_354")
) {
    private const val GROWING_OOZE = "BG36_305"

    override fun canPlay(card: EntitySnapshot, view: BattlegroundsView, handLimit: Int): Boolean =
        card.compId() != GROWING_OOZE && super.canPlay(card, view, handLimit)

    override fun power(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int) =
        if (card.compId() == "BG37_512" && target in view.hand && target?.compId() == GROWING_OOZE) 350 else 0
}
