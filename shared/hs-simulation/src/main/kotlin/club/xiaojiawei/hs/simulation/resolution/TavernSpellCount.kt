package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 招募阶段整局施法计数与按次数成长的增益
 * @author 肖嘉威
 * @date 2026/11/22 05:50
 */
internal object TavernSpellCount {
    const val tag = "NUM_SPELLS_PLAYED_THIS_GAME"
    private const val numericTag = "1780"
    private const val stat = "TAG_SCRIPT_DATA_NUM_2"

    fun observed(tags: Map<String, String>): Int? =
        (tags[tag] ?: tags[numericTag])?.toIntOrNull()?.takeIf { it >= 0 }

    private fun effect(card: CardRuleDefinition?, rules: RuleSet) =
        TavernSpellcraft.playEffects(card, rules).filterIsInstance<Effect.BuffPerSpellsCast>().singleOrNull()

    private fun amount(spell: Effect.BuffPerSpellsCast, count: Int): Int? {
        val value = (count.toLong() / spell.interval + 1) * spell.amount
        return value.toInt().takeIf { value <= Int.MAX_VALUE }
    }

    fun imported(player: EntitySnapshot, entities: Collection<EntitySnapshot>, rules: RuleSet): Int? {
        observed(player.tags)?.let { return it }
        val values = mutableSetOf<Int>()
        for (entity in entities) {
            if (entity.controllerId != player.intTag("PLAYER_ID") || entity.zone !in setOf(
                    ZoneEnum.HAND,
                    ZoneEnum.PLAY
                )
            ) continue
            val amount = (entity.tags[stat] ?: entity.tags["3"])?.toIntOrNull() ?: continue
            val spell = effect(rules.find(entity.cardId), rules) ?: continue
            val progress =
                if (entity.cardType == CardTypeEnum.MINION) entity.tags["TAG_SCRIPT_DATA_NUM_3"] ?: entity.tags["2889"]
                else entity.tags["TAG_SCRIPT_DATA_NUM_1"] ?: entity.tags["2"]
            val remainder = progress?.toIntOrNull()?.takeIf { it in 0 until spell.interval } ?: continue
            if (amount < spell.amount || amount % spell.amount != 0) return null
            val total = (amount.toLong() / spell.amount - 1) * spell.interval + remainder
            if (total > Int.MAX_VALUE) return null
            values += total.toInt()
        }
        return values.singleOrNull()
    }

    fun displayed(
        card: CardRuleDefinition?,
        rules: RuleSet,
        tags: Map<String, String>,
        count: Int?
    ): Map<String, String> {
        if (count == null) return tags
        val spell = effect(card, rules) ?: return tags
        val value = amount(spell, count)?.toString() ?: return tags
        val minion = card?.baseTags?.get("CARDTYPE") == "MINION"
        val progress = (count % spell.interval).toString()
        val progressTag = if (minion) "TAG_SCRIPT_DATA_NUM_3" else "TAG_SCRIPT_DATA_NUM_1"
        val progressId = if (minion) "2889" else "2"
        return buildMap {
            putAll(tags)
            put(stat, value)
            put(progressTag, progress)
            if ("3" in tags) put("3", value)
            if (progressId in tags) put(progressId, progress)
        }
    }

    private fun current(machine: ResolutionMachine, recruit: RecruitState, player: SimEntity): Int {
        observed(player.tags)?.let { return it }
        val original = machine.informationValue(
            "tavern:spells-cast-on-import:${recruit.playerId}",
            "需要从初始招募快照导入时己方本局已施放的法术总数"
        ).toIntOrNull()?.takeIf { it >= 0 }
            ?: throw UnsupportedMechanic("已施放的法术总数必须为非负整数")
        val count = Math.addExact(original, recruit.spellsCastSinceImport)
        set(machine, player, count)
        return count
    }

    private fun set(machine: ResolutionMachine, player: SimEntity, count: Int) {
        machine.work.set(player.ref, tag, count)
        if (numericTag in player.tags) machine.work.set(player.ref, numericTag, count)
    }

    fun generated(
        machine: ResolutionMachine,
        card: CardRuleDefinition,
        tags: Map<String, String>
    ): Map<String, String> {
        val recruit = machine.work.recruit ?: return tags
        if (effect(card, machine.rules) == null) return tags
        val player = machine.work.freeze().player(recruit.playerId) ?: throw RequiredInformation(
            "player:${recruit.playerId}",
            "缺少招募玩家"
        )
        return displayed(card, machine.rules, tags, current(machine, recruit, player))
    }

    fun buff(machine: ResolutionMachine, context: AbilityContext, spell: Effect.BuffPerSpellsCast) {
        val recruit = machine.work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("施法次数增益需要己方招募阶段")
        val targets = machine.query(context).select(spell.targets)
        if (targets.size > 1) throw UnsupportedMechanic("施法次数增益需要单个随从目标")
        val target = targets.singleOrNull() ?: return
        val player = machine.work.freeze().player(recruit.playerId) ?: throw RequiredInformation(
            "player:${recruit.playerId}",
            "缺少招募玩家"
        )
        val value =
            amount(spell, current(machine, recruit, player)) ?: throw UnsupportedMechanic("施法次数增益超出可表示范围")
        EffectExecutor(machine).enchant(
            target, EnchantmentDefinition(
                "spell-count-buff", mapOf("ATK" to value, "HEALTH" to value),
                duration = EffectDurationEnum.UNTIL_NEXT_RECRUIT
            ), context.source
        )
    }

    fun finish(machine: ResolutionMachine, playerRef: SimEntityRef) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val player = work.entity(playerRef)
        val growing = work.entities.values.filter {
            it.controllerId == recruit.playerId && it.zone in setOf("PLAY", "HAND") &&
                    effect(machine.rules.find(it.cardId), machine.rules) != null
        }
        if (observed(player.tags) == null && growing.isEmpty()) {
            work.recruit = recruit.copy(spellsCastSinceImport = Math.incrementExact(recruit.spellsCastSinceImport))
            return
        }
        val count = Math.incrementExact(current(machine, recruit, player))
        set(machine, player, count)
        work.recruit = recruit.copy(spellsCastSinceImport = 0)
        for (card in growing) work.replace(
            card.copy(
                tags = displayed(
                    machine.rules.find(card.cardId),
                    machine.rules,
                    card.tags,
                    count
                )
            )
        )
    }
}
