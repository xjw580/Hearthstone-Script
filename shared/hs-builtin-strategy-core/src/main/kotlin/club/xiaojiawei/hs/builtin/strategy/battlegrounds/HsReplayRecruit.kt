package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*

/**
 * 根据流派所需的卡牌、目标和先后顺序选择本次招募动作。
 * @author 肖嘉威
 * @date 2026/12/3 21:21
 */
internal class HsReplayRecruit(
    private val view: BattlegroundsView,
    private val actions: List<GameAction>,
    private val isBuff: (String) -> Boolean
) {
    private val board = view.minions
    private val hand = view.hand
    private val handLimit get() = view.snapshot.player(view.playerId).entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10
    private fun card(id: Int) = view.snapshot.entities.getValue(id)
    private fun field(id: String) = board.any { it.compId() == id && !it.isSilenced }
    private fun play(id: String) = actions.filterIsInstance<GameAction.PlayCard>().firstOrNull { card(it.entityId).compId() == id }
    private fun power(id: String, target: EntitySnapshot? = null) = actions.filterIsInstance<GameAction.UsePower>()
        .firstOrNull { card(it.entityId).compId() == id && !card(it.entityId).isSilenced && it.targetEntityId == target?.id }
    private fun buffsCarrier(spell: EntitySnapshot) = isTargetedBuff(spell, isBuff) ||
            spell.compId() in setOf("BG28_897", "BG28_885", "BG28_503", "BG28_814", "BG27_002t")

    private fun force(action: GameAction) = RecruitOptions(listOf(action), action)

    fun overflow(): RecruitOptions {
        val caretaker = board.firstOrNull { it.compId() == "BG37_871" && !it.isSilenced } ?: return RecruitOptions(actions)
        val candidates = board.filter { it.id != caretaker.id && !it.isSilenced &&
                (it.hasTribe(CardRaceEnum.UNDEAD) ||
                        it.compId() in setOf("BG34_694", "BG30_124", "BG30_129", "BG30_125")) }
        val receiver = candidates.maxByOrNull { target ->
            val rituals = view.snapshot.entities.values.count { it.attachedEntityId == target.id && it.cardId == "BG37_900e" && it.zone == ZoneEnum.PLAY }
            (if (target.compId() == "BG34_694") 100 else 0) + rituals * 10 + (if (target.isDeathrattle) 3 else 0)
        }
        if (receiver != null) {
            val activate = power("BG37_871", receiver)
            if (activate != null) {
                play("BG35_883")?.let { return force(it) }
                return force(activate)
            }
        }
        val doomed = view.snapshot.entities.values.filter { it.cardId == "BG34_888e" && it.zone == ZoneEnum.PLAY }
            .mapNotNull { it.attachedEntityId }.toSet()
        return RecruitOptions(actions.filterNot { action ->
            action is GameAction.PlayCard && when (card(action.entityId).compId()) {
                "BG37_900" -> receiver != null && action.targetEntityId != receiver.id
                "BG32_340" -> action.targetEntityId != caretaker.id || !caretaker.isReborn
                else -> action.entityId in doomed && card(action.entityId).compId() in setOf("BG37_871", "BG30_129", "BG25_354", "BG30_124")
            }
        })
    }

    private fun apm(): RecruitOptions {
        val generators = listOf("BG33_823", "BG33_825", "BG_LOE_077")
        for (id in generators) {
            if (!field(id)) play(id)?.let { return force(it) }
        }
        if (field("BG33_825") && hand.any { it.compId() == "BG33_815" }) {
            play("BG33_815")?.let { return force(it) }
        }
        // 悬赏令会重复施放；先打出或出售一张循环牌，留足生成牌位。
        val copies = board.filter { !it.isSilenced && it.compId() == "BG33_825" }
            .maxOfOrNull { if (it.isPremiumMinion()) 3 else 2 } ?: 1
        return RecruitOptions(actions.filterNot { it is GameAction.PlayCard && card(it.entityId).compId() == "BG33_814" &&
                hand.size - 1 + copies > handLimit })
    }

    fun evoker(): RecruitOptions {
        if (!field("BG32_822")) play("BG32_822")?.let { return force(it) }
        return apm()
    }

    fun pirates(): RecruitOptions {
        if (!field("BG33_826")) play("BG33_826")?.let { return force(it) }
        return apm()
    }

    fun demons(): RecruitOptions {
        if (field("BG32_892") && !field("BG32_873") && !field("BG26_174")) {
            play("BG32_873")?.let { return force(it) }
            return RecruitOptions(actions.filterNot { it is GameAction.PlayCard && card(it.entityId).cardType == CardTypeEnum.BATTLEGROUND_SPELL })
        }
        if (!field("BG32_873")) play("BG32_873")?.let { return force(it) }
        if (field("BG31_871")) {
            val buy = actions.filterIsInstance<GameAction.Buy>().firstOrNull {
                val id = card(it.entityId).compId()
                id in setOf("BG32_873", "BG32_892", "BG33_823", "BG33_825") && !field(id) && hand.none { c -> c.compId() == id }
            }
            if (buy != null && hand.size < handLimit) return force(buy)
        }
        if (field("BG37_006") && !field("BG33_823")) {
            val taunt = actions.filterIsInstance<GameAction.PlayCard>().firstOrNull { a ->
                card(a.entityId).compId() in setOf("BG28_503", "BG27_002t") &&
                        a.targetEntityId?.let(::card)?.let { it.compId() == "BG37_006" && !it.isTaunt && !it.isSilenced } == true
            }
            taunt?.let { return force(it) }
        }
        if (field("BG32_873") && !field("BG32_892")) play("BG32_892")?.let { return force(it) }
        if (!field("BG31_871")) play("BG31_871")?.let { return force(it) }
        return apm()
    }

    fun murlocs(): RecruitOptions {
        if (!field("BG33_893")) play("BG33_893")?.let { return force(it) }
        if (!field("BG37_022")) play("BG37_022")?.let { return force(it) }
        val reserve = hand.filter { it.compId() == "BG31_149" && it.booleanTag("VENOMOUS") }
            .maxByOrNull { it.attack }?.takeIf { field("BG27_556") }
        val available = if (reserve == null) actions else actions.filterNot {
            it is GameAction.PlayCard && (it.entityId == reserve.id ||
                    card(it.entityId).compId() == "BG37_864" && it.targetEntityId != reserve.id)
        }
        val battlecry = available.filterIsInstance<GameAction.PlayCard>().any { card(it.entityId).isBattlecry }
        if (battlecry) {
            for (id in listOf("BG_LOE_077", "BGS_Treasures_030", "BG28_509")) {
                if (id == "BG28_509" && field("BG_LOE_077")) continue
                play(id)?.let { return force(it) }
            }
        }
        return RecruitOptions(available)
    }

    fun quilboar(): RecruitOptions {
        val shaman = board.filter { it.compId() == "BG35_431" && !it.isSilenced }
            .maxByOrNull { (if (it.isPremiumMinion()) 10 else 0) + bonusKeywords(it) } ?: return RecruitOptions(actions)
        val buff = actions.filterIsInstance<GameAction.PlayCard>().firstOrNull {
            it.targetEntityId == shaman.id && when (card(it.entityId).compId()) {
                "BG20_GEM_DivineShield" -> !shaman.isDivineShield
                "BG20_GEM_Reborn" -> !shaman.isReborn
                "BG20_GEM_Taunt", "BG28_503" -> !shaman.isTaunt
                else -> false
            }
        }
        val next = buff ?: power("BG37_312", shaman) ?: power("BG31_301", shaman)
        return next?.let(::force) ?: RecruitOptions(actions)
    }

    fun dragonstorm(): RecruitOptions {
        val sovereign = power("BG37_011")
        if (sovereign != null && actions.filterIsInstance<GameAction.PlayCard>().any {
                val c = card(it.entityId)
                c.cardType == CardTypeEnum.MINION && (c.hasTribe(CardRaceEnum.DRAGON) ||
                        c.compId() in chromadrakes)
            }) return force(sovereign)
        // 暮光截击飞龙会生成多彩幼龙，手牌已满时先腾出位置。
        return RecruitOptions(actions.filterNot { it is GameAction.UsePower && card(it.entityId).compId() == "BG31_301" &&
                it.targetEntityId?.let(::card)?.compId() == "BG37_012" && hand.size >= handLimit })
    }

    fun triggerScaling(engineId: String): RecruitOptions {
        val options = actions.filterIsInstance<GameAction.UsePower>().filter {
            card(it.entityId).compId() == "BG31_301" && it.targetEntityId?.let(::card)?.let { target ->
                target.compId() == engineId && !target.isSilenced
            } == true
        }
        val best = options.maxByOrNull {
            val target = card(requireNotNull(it.targetEntityId))
            val amount = target.intTag("TAG_SCRIPT_DATA_NUM_1").coerceAtLeast(1)
            amount * if (target.isPremiumMinion()) 2 else 1
        } ?: return RecruitOptions(actions)
        return RecruitOptions(actions.filterNot { it in options && it != best })
    }

    fun ooze(): RecruitOptions {
        val generator = board.firstOrNull { it.compId() == "BG37_514" && !it.isReborn && !it.isSilenced }
        val available = actions.filterNot { a ->
            when (a) {
                is GameAction.PlayCard -> card(a.entityId).compId() == "BG36_305"
                is GameAction.UsePower -> {
                    val id = card(a.entityId).compId()
                    (id == "BG37_512" || id == "BG37_052") && !safeOozeDiscard(id, a.targetEntityId)
                }
                else -> false
            }
        }
        val reborn = available.filterIsInstance<GameAction.UsePower>().firstOrNull { card(it.entityId).compId() == "BG37_512" }
        if (generator != null && reborn != null) {
            if (board.firstOrNull()?.id == generator.id) return force(reborn)
            available.filterIsInstance<GameAction.MoveMinion>().firstOrNull { it.entityId == generator.id && it.position == 0 }
                ?.let { return force(it) }
        }
        val discard = available.filterIsInstance<GameAction.UsePower>().filter { card(it.entityId).compId() == "BG37_052" }
            .maxByOrNull { neighbors(it.targetEntityId).size }
        if (discard != null) return force(discard)
        return if (generator != null && reborn != null) RecruitOptions(available - reborn) else RecruitOptions(available)
    }

    private fun neighbors(id: Int?): List<EntitySnapshot> {
        val i = hand.indexOfFirst { it.id == id }
        if (i < 0) return emptyList()
        return hand.subList(maxOf(0, i - 1), minOf(hand.size, i + 2))
    }

    private fun safeOozeDiscard(source: String, id: Int?): Boolean {
        if (hand.none { it.id == id && it.compId() == "BG36_305" }) return false
        if (source == "BG37_512") return true
        if (hand.any { it.compId() != "BG36_305" } && hand.map { it.zonePosition } != (1..hand.size).toList()) return false
        return neighbors(id).all { it.compId() == "BG36_305" }
    }

    fun targetedScaling(receiverId: String): RecruitOptions {
        val receiver = board.filter { it.compId() == receiverId && !it.isSilenced }
            .maxByOrNull { if (it.isPremiumMinion()) 1 else 0 } ?: return RecruitOptions(actions)
        val casts = actions.filterIsInstance<GameAction.PlayCard>()
            .filter { it.targetEntityId == receiver.id && buffsCarrier(card(it.entityId)) }
        if (casts.isEmpty()) return RecruitOptions(actions)
        if (!field("BG35_883")) play("BG35_883")?.let { return force(it) }
        val reborn = if (receiverId == "BG36_640" && view.hasYshaarj() && !receiver.isReborn)
            casts.firstOrNull { card(it.entityId).compId() == "BG37_892" } else null
        return force(reborn ?: casts.first())
    }

    companion object {
        val chromadrakes = setOf("BG34_634t", "BG34_635t", "BG34_636t", "BG34_637t", "BG34_638t")
    }
}

internal class RecruitOptions(val actions: List<GameAction>, val priority: GameAction? = null)

private fun bonusKeywords(c: EntitySnapshot) =
    listOf(c.isTaunt, c.isDivineShield, c.isReborn, c.isWindfury || c.isMegaWindfury,
        c.booleanTag("VENOMOUS"), c.booleanTag("RESILIENT")).count { it }

internal fun dragonRecipientValue(card: EntitySnapshot, view: BattlegroundsView): Int {
    if (card.cardType != CardTypeEnum.MINION || !card.hasTribe(CardRaceEnum.DRAGON) ||
        view.minions.none { it.compId() == "BG24_003" && !it.isSilenced }) return 0
    return 170 + bonusKeywords(card) * 45
}

internal fun menagerieRecipientValue(card: EntitySnapshot, view: BattlegroundsView): Int {
    if (card.cardType != CardTypeEnum.MINION) return 0
    val types = secondaryRaceTags.keys.filter { card.hasTribe(it) }
    if (types.isEmpty()) return 0
    val others = view.minions.filter { it.id != card.id && it.cardRace != CardRaceEnum.ALL }
    val coverage = if (card.cardRace == CardRaceEnum.ALL || types.any { race -> others.none { it.hasTribe(race) } }) 280 else 50
    return coverage + bonusKeywords(card) * 45
}

private val secondaryRaceTags = mapOf(CardRaceEnum.PIRATE to "2522", CardRaceEnum.DRAGON to "2523",
    CardRaceEnum.UNDEAD to "2534", CardRaceEnum.MURLOC to "2536", CardRaceEnum.DEMON to "2537",
    CardRaceEnum.MECHANICAL to "2539", CardRaceEnum.ELEMENTAL to "2540", CardRaceEnum.BEAST to "2542",
    CardRaceEnum.QUILBOAR to "2546", CardRaceEnum.NAGA to "2553", CardRaceEnum.ABERRATION to null)

private fun EntitySnapshot.hasTribe(race: CardRaceEnum) = cardRace == race || cardRace == CardRaceEnum.ALL ||
        secondaryRaceTags[race]?.let(::booleanTag) == true

internal fun BattlegroundsView.hasYshaarj() = snapshot.player(playerId).secrets.any {
    it.cardId == "BG_OldGod" && (it.tags["BACON_EVOLUTION_CARD_ID"] ?: it.tags["2519"])?.toIntOrNull() in setOf(132532, 134634)
}
