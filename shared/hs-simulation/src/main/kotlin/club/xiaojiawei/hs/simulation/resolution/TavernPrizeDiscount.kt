package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 底价销售授予的回合内酒馆法术折扣
 * @author 肖嘉威
 * @date 2026/12/2 18:43
 */
internal object TavernPrizeDiscount {
    private const val tracker = "BGS_Treasures_104pe"

    fun enchantment(amount: Int): EnchantmentDefinition {
        val discount = EnchantmentDefinition("darkmoon-prize-spell-price", mapOf("COST" to -amount))
        val aura = AbilityDefinition(
            "discount-tavern-spells", AbilityKindEnum.AURA, condition = RuleCondition.InFriendlyRecruit,
            aura = AuraDefinition(EntitySelector.TavernSpellBuyButtons, discount)
        )
        return EnchantmentDefinition(tracker, abilities = listOf(aura), duration = EffectDurationEnum.END_OF_TURN)
    }

    fun observed(entity: EntitySnapshot, target: EntitySnapshot?, rules: RuleSet): EnchantmentDefinition? {
        if (entity.cardId != tracker || entity.cardType != CardTypeEnum.ENCHANTMENT || entity.zone != ZoneEnum.PLAY ||
            target?.cardType !in setOf(CardTypeEnum.PLAYER, CardTypeEnum.HERO)
        ) return null
        val amount = (entity.tags["TAG_SCRIPT_DATA_NUM_1"] ?: entity.tags["2"]
        ?: rules["BGS_Treasures_104"]?.baseTags?.get("TAG_SCRIPT_DATA_NUM_1"))
            ?.toIntOrNull() ?: return null
        return enchantment(amount)
    }
}
