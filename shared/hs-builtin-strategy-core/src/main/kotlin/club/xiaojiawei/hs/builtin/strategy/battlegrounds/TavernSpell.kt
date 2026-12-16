package club.xiaojiawei.hs.builtin.strategy.battlegrounds

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.CardDefinitions
import club.xiaojiawei.hs.sdk.HostServices
import club.xiaojiawei.hs.sdk.SpellClassification

/**
 * 酒馆手牌法术的通用收益与施放条件。
 * @author 肖嘉威
 * @date 2026/11/19 21:08
 */
internal fun commonSpellScore(card: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView, handLimit: Int, isBuff: (String) -> Boolean = { false }): Int {
    if (!card.isSpell) return 0
    if (card.isSilenced) return 0
    invocationScore(card, target, view)?.let { return it }
    if (card.cardId == "BG28_520") {
        return if (target != null && target in view.minions && !target.isTaunt) 10 + target.attack.coerceIn(0, 20) else 0
    }
    if (target != null) {
        return if (target in view.minions && isTargetedBuff(card, isBuff)) 10 + target.attack.coerceIn(0, 20) else 0
    }
    if (targetedBuff(card)) return 0
    if (card.isCoin) return 10
    return when (card.cardId) {
        "TB_BaconShop_Triples_01" -> 10
        "BG28_884", "BG33_815" -> 10
        "BG33_813" -> if (view.minions.isNotEmpty()) 12 else 0
        "BG33_811", "BG33_812", "BG28_168", "BG36_246" -> view.minions.size.coerceAtMost(4) * 4
        "BG33_814" -> {
            val copies = view.minions.filter { !it.isSilenced && it.compId() == "BG33_825" }
                .maxOfOrNull { if (it.isPremiumMinion()) 3 else 2 } ?: 1
            if (view.minions.isNotEmpty() && view.hand.size - 1 + copies <= handLimit) 1 else 0
        }
        // 客户端已提供合法的无目标出牌动作。
        else -> 1
    }
}

internal fun invocationScore(spell: EntitySnapshot, target: EntitySnapshot?, view: BattlegroundsView): Int? {
    if (spell.cardId !in ELEMENTAL_INVOCATIONS) return null
    if (target == null || target !in view.minions || spell.isSilenced) return 0
    val attack = target.attack.coerceAtLeast(0)
    val health = target.health.coerceAtLeast(0)
    val base = 10 + attack.coerceAtMost(20)
    // 2540 是双种族随从的额外元素种族标记；酒馆的元素池也包含其他种族的配合牌。
    if (target.cardRace != CardRaceEnum.ELEMENTAL && target.cardRace != CardRaceEnum.ALL && !target.booleanTag("2540")) return base
    val bonus = when (spell.cardId) {
        WATER -> if (target.isDivineShield) 0 else 20 + attack.coerceAtMost(80)
        EARTH -> if (target.isTaunt) 0 else 15 + health.coerceAtMost(40) + (if (target.isDivineShield) 15 else 0)
        FIRE -> if (target.isReborn) 0 else 20 + attack.coerceAtMost(40) + (if (target.isDeathrattle) 40 else 0)
        AIR -> if (target.isWindfury || target.isMegaWindfury) 0 else 20 + attack.coerceAtMost(80)
        else -> error("未知元素祈咒：${spell.cardId}")
    }
    return base + bonus
}

internal fun tavernBuffClassifier(services: HostServices): (String) -> Boolean {
    if (services.cards.availability != CardDefinitions.AvailabilityEnum.AVAILABLE) return { false }
    return { id ->
        val card = services.cards.uniqueByCardId(id)
        when (card?.type) {
            CardTypeEnum.SPELL.name, CardTypeEnum.BATTLEGROUND_SPELL.name ->
                services.spells !== SpellClassification.UNAVAILABLE && services.spells.isBattlegroundsMinionBuff(card)
            CardTypeEnum.HERO_POWER.name -> services.isTargetedHeroPowerStatBuff(card)
            else -> false
        }
    }
}

internal fun isTargetedBuff(card: EntitySnapshot, isBuff: (String) -> Boolean) =
    card.isSpell && (targetedBuff(card) || card.cardId.isNotEmpty() && isBuff(card.cardId))

internal fun gem(card: EntitySnapshot) = card.cardId in GEMS
internal fun targetedBuff(card: EntitySnapshot) = gem(card) || card.cardId in TARGETED_BUFFS || card.cardId in ELEMENTAL_INVOCATIONS

private val GEMS = setOf("BG20_GEM", "BG20_GEM_DivineShield", "BG20_GEM_Taunt", "BG20_GEM_Reborn")
private val TARGETED_BUFFS = setOf("BG36_624", "EBG_Spell_014", "BG32_815", "BG32_337")
private const val WATER = "BG37_890"
private const val EARTH = "BG37_891"
private const val FIRE = "BG37_892"
private const val AIR = "BG37_893"
internal val ELEMENTAL_INVOCATIONS = setOf(WATER, EARTH, FIRE, AIR)
