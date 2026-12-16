package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆深沉蓝调的施放计数与招募阶段增益
 * @author 肖嘉威
 * @date 2026/11/22 05:30
 */
internal object TavernDeepBlues {
    private const val trackerId = "BG26_502pe"
    private const val attack = "TAG_SCRIPT_DATA_NUM_1"
    private const val health = "TAG_SCRIPT_DATA_NUM_2"

    fun trackers(entities: Collection<EntitySnapshot>, player: EntitySnapshot) = entities.filter {
        it.cardId == trackerId && it.cardType == CardTypeEnum.ENCHANTMENT && it.zone == ZoneEnum.PLAY &&
                it.controllerId == player.intTag("PLAYER_ID") && (it.attachedEntityId == null || it.attachedEntityId == player.id)
    }

    private fun effect(card: CardRuleDefinition?, rules: RuleSet): Effect.CastDeepBlues? {
        return TavernSpellcraft.playEffects(card, rules).filterIsInstance<Effect.CastDeepBlues>().singleOrNull()
    }

    fun importedCount(
        entities: Collection<EntitySnapshot>,
        owner: Int,
        trackers: List<EntitySnapshot>,
        rules: RuleSet
    ): Int? {
        val counts = trackers.map { (it.tags[attack] ?: it.tags["2"])?.toIntOrNull()?.takeIf { value -> value >= 0 } }
        val known = counts.filterNotNull().sumOf(Int::toLong)
        if (trackers.isNotEmpty() && counts.all { it != null }) return known.toInt().takeIf { known <= Int.MAX_VALUE }
        val inferred = mutableSetOf<Int>()
        for (entity in entities) {
            if (entity.controllerId != owner || entity.zone !in setOf(ZoneEnum.HAND, ZoneEnum.PLAY)) continue
            val first = entity.tags[attack] ?: entity.tags["2"]
            val second = entity.tags[health] ?: entity.tags["3"]
            if (first == null && second == null) continue
            val spell = effect(rules.find(entity.cardId), rules) ?: continue
            for ((raw, base) in listOf(first to spell.attack, second to spell.health)) {
                if (raw == null) continue
                val value = raw.toIntOrNull() ?: return null
                if (value < base || value % base != 0) return null
                inferred += value / base - 1
            }
        }
        if (inferred.isEmpty() && trackers.isEmpty()) return 0
        return inferred.singleOrNull()?.takeIf { it >= known && (it > 0 || trackers.isEmpty()) }
    }

    private fun played(machine: ResolutionMachine, recruit: RecruitState): Int =
        recruit.deepBluesPlayed ?: machine.informationValue(
            "tavern:deep-blues-played:${recruit.playerId}",
            "需要己方本局已施放深沉蓝调的次数"
        ).toIntOrNull()?.takeIf { it >= 0 }
        ?: throw UnsupportedMechanic("深沉蓝调的施放次数必须为非负整数")

    private fun stats(spell: Effect.CastDeepBlues, played: Int): Map<String, String>? {
        val times = played.toLong() + 1
        val attackValue = times * spell.attack
        val healthValue = times * spell.health
        if (attackValue > Int.MAX_VALUE || healthValue > Int.MAX_VALUE) return null
        return mapOf(attack to attackValue.toString(), health to healthValue.toString())
    }

    fun stats(card: CardRuleDefinition?, rules: RuleSet, played: Int): Map<String, String> =
        effect(card, rules)?.let { stats(it, played) }.orEmpty()

    fun displayed(tags: Map<String, String>, stats: Map<String, String>): Map<String, String> {
        if (stats.isEmpty()) return tags
        return tags + stats + buildMap {
            if ("2" in tags) put("2", stats.getValue(attack))
            if ("3" in tags) put("3", stats.getValue(health))
        }
    }

    fun generatedStats(machine: ResolutionMachine, card: CardRuleDefinition): Map<String, String> {
        val spell = effect(card, machine.rules) ?: return emptyMap()
        return stats(spell, played(machine, requireNotNull(machine.work.recruit)))
            ?: throw UnsupportedMechanic("深沉蓝调的增益超出可表示范围")
    }

    fun cast(machine: ResolutionMachine, context: AbilityContext, spell: Effect.CastDeepBlues) {
        val work = machine.work
        val recruit = work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("深沉蓝调需要己方招募阶段")
        val targets = machine.query(context).select(spell.targets)
        if (targets.size > 1) throw UnsupportedMechanic("深沉蓝调需要单个随从目标")
        val target = targets.singleOrNull() ?: return
        val total = played(machine, recruit)
        val buff = stats(spell, total) ?: throw UnsupportedMechanic("深沉蓝调的增益超出可表示范围")
        EffectExecutor(machine).enchant(
            target, EnchantmentDefinition(
                "BG26_502e",
                mapOf("ATK" to buff.getValue(attack).toInt(), "HEALTH" to buff.getValue(health).toInt()),
                duration = EffectDurationEnum.UNTIL_NEXT_RECRUIT
            ), context.source
        )
        val next = Math.incrementExact(total)
        val player = work.freeze().player(recruit.playerId) ?: throw RequiredInformation(
            "player:${recruit.playerId}",
            "缺少招募玩家"
        )
        val trackers = work.zone(recruit.playerId, "PLAY").filter {
            it.cardId == trackerId && it.tags["CARDTYPE"] == "ENCHANTMENT" &&
                    it.number("ATTACHED") in setOf(null, 0, recruit.actionId(player.ref))
        }
        if (trackers.isNotEmpty()) {
            val first = trackers.firstOrNull { it.number(attack) != null || it.number("2") != null } ?: trackers.first()
            val previous = first.number(attack) ?: first.number("2")
            ?: if (trackers.size == 1) total else machine.number(first.ref, attack)
            val updated = Math.incrementExact(previous)
            work.set(first.ref, attack, updated)
            if ("2" in first.tags) work.set(first.ref, "2", updated)
        }
        work.recruit = recruit.copy(deepBluesPlayed = next)
        for (card in work.entities.values.toList()) {
            if (card.controllerId != recruit.playerId || card.zone !in setOf("PLAY", "HAND")) continue
            val values = stats(machine.rules.find(card.cardId), machine.rules, next)
            if (values.isEmpty()) continue
            work.replace(card.copy(tags = displayed(card.tags, values)))
        }
    }
}
