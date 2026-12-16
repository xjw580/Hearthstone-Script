package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 回响咆哮、巨龙风暴及其回合结束成长附魔
 * @author 肖嘉威
 * @date 2026/12/2 18:19
 */
internal object TavernDragonGrowth {
    private val grants = mapOf("BG28_814e" to "BG28_814", "BG37_311e" to "BG37_311")
    private val stats = setOf("BG28_814e2", "BG37_311e2", "BG28_590e")

    fun recurring(spellId: String, attack: Int, health: Int): EnchantmentDefinition {
        val grow = Effect.ModifyStats(EntitySelector.Self, IntValue.Constant(attack), IntValue.Constant(health))
        val ability = AbilityDefinition("$spellId-grow", AbilityKindEnum.TRIGGER,
            trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn()), program = EffectProgram(listOf(grow)))
        return EnchantmentDefinition(spellId, abilities = listOf(ability))
    }

    fun observed(entity: EntitySnapshot, target: EntitySnapshot?): EnchantmentDefinition? {
        if (entity.cardType != CardTypeEnum.ENCHANTMENT || entity.zone != ZoneEnum.PLAY || target?.cardType != CardTypeEnum.MINION) return null
        val spellId = grants[entity.cardId]
        if (spellId == null && entity.cardId !in stats) return null
        val attack = (entity.tags["TAG_SCRIPT_DATA_NUM_1"] ?: entity.tags["2"])?.toIntOrNull() ?: return null
        val health = (entity.tags["TAG_SCRIPT_DATA_NUM_2"] ?: entity.tags["3"])?.toIntOrNull() ?: return null
        return if (spellId == null) EnchantmentDefinition(entity.cardId, mapOf("ATK" to attack, "HEALTH" to health))
        else recurring(spellId, attack, health)
    }
}
