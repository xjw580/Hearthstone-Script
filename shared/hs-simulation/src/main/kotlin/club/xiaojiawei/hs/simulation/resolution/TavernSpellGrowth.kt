package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 按酒馆法术次数成长的随从卡面属性
 * @author 肖嘉威
 * @date 2026/12/2 18:28
 */
internal object TavernSpellGrowth {
    private const val total = "SIM_TAVERN_SPELLS_SINCE_IMPORT"
    private const val turn = "SIM_TAVERN_SPELLS_THIS_RECRUIT"
    private const val freshTurn = "SIM_TAVERN_SPELLS_OBSERVED_TURN_START"

    fun improveDisplayed(machine: ResolutionMachine, context: AbilityContext) {
        val source = machine.work.entity(context.source)
        val tags = listOf("TAG_SCRIPT_DATA_NUM_1", "TAG_SCRIPT_DATA_NUM_2")
        val previous = tags.map { machine.number(source.ref, it) }
        val improved = machine.currentEffectInformation("tavern:improved-stats:${source.ref}",
            "需要 ${source.cardId} 触发后显示的攻击力与生命值增益，以逗号分隔").split(',').map { it.trim().toIntOrNull() }
        if (improved.size != 2 || improved.indices.any { (improved[it] ?: 0) <= previous[it] })
            throw UnsupportedMechanic("增长后的攻血增益均须高于原有值")
        for (index in tags.indices) machine.work.set(source.ref, tags[index], requireNotNull(improved[index]))
    }

    fun record(machine: ResolutionMachine, owner: Int) {
        val player = machine.work.freeze().player(owner) ?: throw RequiredInformation("player:$owner", "缺少酒馆施法玩家")
        for (tag in listOf(total, turn)) machine.work.set(player.ref, tag, Math.incrementExact(player.number(tag) ?: 0))
    }

    fun newTurn(machine: ResolutionMachine, player: SimEntity, combatPlayer: SimEntity) {
        combatPlayer.number(total)?.let { machine.work.set(player.ref, total, it) }
        machine.work.set(player.ref, turn, 0)
        machine.work.set(player.ref, freshTurn, 1)
    }

    fun stats(machine: ResolutionMachine, context: AbilityContext, form: String, thisTurn: Boolean): Pair<Int, Int> {
        val player = requireNotNull(machine.work.freeze().player(context.controllerId))
        val rule = requireNotNull(machine.rules[form])
        val printed = rule.baseTags.getValue("TAG_SCRIPT_DATA_NUM_1").toInt() to rule.baseTags.getValue("TAG_SCRIPT_DATA_NUM_2").toInt()
        val source = machine.work.entity(context.source)
        val observed = sequenceOf(source) + machine.work.entities.values.asSequence().filter { it.zone in setOf("PLAY", "HAND") }
        val sample = observed.filter { it.cardId == form && it.ref is SimEntityRef.Observed &&
            (it.controllerId == context.controllerId || it.controllerId == machine.work.recruit?.shopkeeperId) }
            .firstNotNullOfOrNull(::read)
        val count = player.number(if (thisTurn) turn else total) ?: 0
        val baseline = when {
            thisTurn && player.number(freshTurn) == 1 || player.number("SIM_TAVERN_SPELLS_FROM_OPENING") == 1 -> printed
            sample != null -> sample
            player.number("TURN") == 1 && (player.number("NUM_SPELLS_PLAYED_THIS_GAME") ?: player.number("1780")) == count -> printed
            else -> amounts(machine, "tavern:spell-growth-base:$form:${context.controllerId}",
                "需要导入对局时 $form 卡面显示的攻击力与生命值，格式为 攻击力/生命值")
        }
        if (count == 0) return baseline
        val step = amounts(machine, "tavern:spell-growth-step:$form", "需要 $form 每施放一张酒馆法术后的卡面增量，格式为 攻击力/生命值")
        return Math.addExact(baseline.first, Math.multiplyExact(count, step.first)) to
            Math.addExact(baseline.second, Math.multiplyExact(count, step.second))
    }

    private fun read(entity: SimEntity): Pair<Int, Int>? {
        val attack = entity.number("TAG_SCRIPT_DATA_NUM_1") ?: entity.number("2") ?: return null
        val health = entity.number("TAG_SCRIPT_DATA_NUM_2") ?: entity.number("3") ?: return null
        return attack to health
    }

    private fun amounts(machine: ResolutionMachine, key: String, prompt: String): Pair<Int, Int> {
        val values = machine.informationValue(key, prompt).split('/').map { it.trim().toIntOrNull()?.takeIf { value -> value >= 0 } }
        if (values.size != 2 || values.any { it == null }) throw UnsupportedMechanic(prompt)
        return requireNotNull(values[0]) to requireNotNull(values[1])
    }
}
