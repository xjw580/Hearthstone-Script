package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 手牌磁力随从的合体落位与附魔结算
 * @author 肖嘉威
 * @date 2026/12/2 02:51
 */
internal object MagneticPlay {
    val keywords = setOf("TAUNT", "DIVINE_SHIELD", "WINDFURY", "MEGA_WINDFURY", "STEALTH", "REBORN", "RUSH",
        "CHARGE", "VENOMOUS", "POISONOUS", "ELUSIVE", "IMMUNE", "CLEAVE", "LIFESTEAL", "SPELLPOWER",
        "DEATHRATTLE", "AURA", "TRIGGER_VISUAL", "CANT_BE_TARGETED_BY_SPELLS", "CANT_BE_TARGETED_BY_HERO_POWERS",
        "KEYWORD_RESILIENT")

    fun targets(state: SimulationState, card: SimEntity, definition: CardRuleDefinition): Map<Int, SimEntityRef> {
        val magnetic = card.number("MAGNETIC") ?: card.number("MODULAR") ?: definition.baseTags["MAGNETIC"]?.toIntOrNull()
        if (card.zone != "HAND" || card.tags["CARDTYPE"] != "MINION" || (magnetic ?: 0) <= 0 || card.number("SILENCED") == 1)
            return emptyMap()
        val eligible = state.entities.values.filter { target ->
            target.controllerId == card.controllerId && target.zone == "PLAY" && target.tags["CARDTYPE"] == "MINION" &&
                    (target.number("DORMANT") ?: 0) == 0 && (target.number("UNTOUCHABLE") ?: 0) == 0 &&
                    (target.races?.let { ResolutionQuery.includesRace(it, CardRaceEnum.MECHANICAL) } == true ||
                            target.number("BACON_SUBSET_MECH") == 1 ||
                            CardRaceEnum.fromTag(target.tags["CARDRACE"]) in setOf(CardRaceEnum.MECHANICAL, CardRaceEnum.ALL))
        }
        return eligible.associate { target ->
            val position = target.position ?: throw RequiredInformation(
                ResolutionQuery.attributeKey(target.ref, "ZONE_POSITION"), "磁力合体需要机械在战场上的位置")
            position - 1 to target.ref
        }
    }

    fun attach(machine: ResolutionMachine, card: SimEntity, target: SimEntityRef) {
        val work = machine.work
        val executor = EffectExecutor(machine)
        val current = machine.rules.find(card.cardId) ?: throw UnsupportedMechanic("磁力来源缺少卡牌规则")
        val temp = card.enchantments.filter { it.definition.duration != EffectDurationEnum.PERMANENT }
        val tempIds = temp.mapTo(mutableSetOf()) { it.id }
        val auras = work.auraContributions.filter { it.target == card.ref }
        val transferred = setOf("ATK", "HEALTH") + keywords
        val stats = buildMap {
            for (tag in transferred) {
                val value = if (tag == "ATK" || tag == "HEALTH") machine.number(card.ref, tag)
                    else card.number(tag) ?: current.baseTags[tag]?.toIntOrNull() ?: 0
                val gain = value - auras.sumOf { it.modifiers[tag] ?: 0 } - temp.sumOf { it.definition.modifiers[tag] ?: 0 }
                if (gain != 0) put(tag, gain)
            }
        }
        val scriptData = (current.baseTags + card.tags).filterKeys { it.startsWith("TAG_SCRIPT_DATA_NUM_") }.mapValues { it.value.toInt() }
        val abilities = card.abilities.filter { it.enabled }.map { ability ->
            ability.copy(origin = AbilityOriginEnum.GRANTED).bindSourceScriptData(scriptData)
        }
        val permanent = abilities.filterNot { it.enchantmentId in tempIds }
        executor.enchant(target, EnchantmentDefinition("magnetic", stats, permanent.map { it.definition }), card.ref, permanent)
        for (enchantment in temp) {
            val inherited = abilities.filter { it.enchantmentId == enchantment.id }
            val modifiers = enchantment.definition.modifiers.filterKeys { it in transferred }
            if (modifiers.isEmpty() && inherited.isEmpty()) continue
            val definition = EnchantmentDefinition(enchantment.definition.id, modifiers, inherited.map { it.definition },
                enchantment.definition.duration, enchantment.definition.removableBySilence)
            executor.enchant(target, definition, enchantment.source, inherited)
        }
        val source = work.entity(card.ref)
        work.replace(source.copy(tags = source.tags + mapOf("ZONE" to "SETASIDE", "ZONE_POSITION" to "0")))
        work.compact(requireNotNull(card.controllerId), "HAND")
        val recruit = work.recruit ?: return
        recruit.pool?.let { work.recruit = recruit.copy(pool = it.release(listOf(card.ref))) }
        machine.emit(EventKindEnum.MAGNETIZED, card.ref, target)
    }
}
