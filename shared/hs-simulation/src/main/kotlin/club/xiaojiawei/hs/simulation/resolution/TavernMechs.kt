package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.EnchantmentDefinition
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 酒馆机械的圣盾与磁力成长结算
 * @author 肖嘉威
 * @date 2026/12/2 18:02
 */
internal object TavernMechs {
    const val extraShieldHits = "BACON_EXTRA_DIVINE_SHIELD_HITS"
    const val automatonCount = "BACON_ANCESTRAL_AUTOMATONS_SUMMONED"
    val automatons = setOf("BG_TTN_401", "BG_TTN_401_G")

    fun automatonTracker(card: EntitySnapshot, snapshot: GameSnapshot): Boolean {
        if (card.zone != ZoneEnum.PLAY || card.cardType != CardTypeEnum.ENCHANTMENT) return false
        val recipient = snapshot.entities[card.attachedEntityId] ?: return false
        return when (card.cardId) {
            "BG_TTN_401pe" -> recipient.cardType == CardTypeEnum.PLAYER && trackerCount(card) != null
            "BG_TTN_401e" -> recipient.cardId in automatons && !recipient.isSilenced
            else -> false
        }
    }

    fun trackerCount(card: EntitySnapshot): Int? =
        (card.tags["TAG_SCRIPT_DATA_NUM_1"] ?: card.tags["2"])?.toIntOrNull()?.takeIf { it >= 0 }

    fun copySoldStats(
        machine: ResolutionMachine,
        executor: EffectExecutor,
        context: AbilityContext,
        token: SimEntityRef
    ) {
        val sold = context.lastKnown?.entity ?: throw UnsupportedMechanic("磁力卫星需要出售前的随从状态")
        val modifiers = buildMap {
            for (tag in listOf("ATK", "HEALTH")) {
                val value = sold.number(tag) ?: throw UnsupportedMechanic("出售随从缺少属性：$tag")
                put(tag, Math.subtractExact(value, machine.number(token, tag)))
            }
            for (tag in ResolutionQuery.bonusKeywordTags) {
                if ((sold.number(tag) ?: 0) > 0) put(tag, 1)
            }
        }
        executor.enchant(token, EnchantmentDefinition("BG31_171te", modifiers), sold.ref)
    }

    fun reinforceShields(machine: ResolutionMachine, executor: EffectExecutor, context: AbilityContext, extra: Int) {
        require(extra > 0)
        for (target in machine.query(context).select(EntitySelector.Adjacent())) {
            if (machine.number(target, "DIVINE_SHIELD") > 0) {
                val previous = machine.work.entity(target).number(extraShieldHits) ?: 0
                machine.work.set(target, extraShieldHits, Math.addExact(previous, extra))
            } else {
                executor.enchant(
                    target,
                    EnchantmentDefinition("divine-shield", mapOf("DIVINE_SHIELD" to 1)),
                    context.source
                )
            }
        }
    }

}
