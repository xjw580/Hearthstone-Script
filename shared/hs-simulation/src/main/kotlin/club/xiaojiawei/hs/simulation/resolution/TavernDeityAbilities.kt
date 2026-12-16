package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.EnchantmentDefinition
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 酒馆神明唤醒与亡语的随从效果
 * @author 肖嘉威
 * @date 2026/12/2 17:36
 */
internal object TavernDeityAbilities {
    fun shareStats(machine: ResolutionMachine, context: AbilityContext, multiplier: Int) {
        val work = machine.work
        val source = context.source
        val recipients = work.zone(context.controllerId, "PLAY").filter {
            it.ref != source && it.tags["CARDTYPE"] == "MINION" && it.ref !in machine.destroyed &&
                    machine.number(it.ref, "HEALTH") > machine.number(it.ref, "DAMAGE") &&
                    (it.number("DORMANT") ?: 0) == 0 && (it.number("UNTOUCHABLE") ?: 0) == 0
        }.map { it.ref }
        if (recipients.isEmpty()) return
        fun shares(amount: Int): Map<SimEntityRef, Int> {
            val total = amount.coerceAtLeast(0).toLong() * multiplier
            val base = total / recipients.size
            val extra = machine.selectRandom(recipients, (total % recipients.size).toInt(), true).toSet()
            return recipients.associateWith { Math.toIntExact(base + if (it in extra) 1 else 0) }
        }

        val attack = shares(machine.number(source, "ATK"))
        val health = shares(machine.number(source, "HEALTH") - machine.number(source, "DAMAGE"))
        val executor = EffectExecutor(machine)
        for (target in recipients) {
            val stats =
                mapOf("ATK" to attack.getValue(target), "HEALTH" to health.getValue(target)).filterValues { it > 0 }
            if (stats.isNotEmpty()) executor.enchant(target, EnchantmentDefinition("BGFYM_000e", stats), source)
        }
    }

    fun summonFallen(machine: ResolutionMachine, context: AbilityContext, count: Int) {
        val owner = context.controllerId
        val dead = machine.firstFallenAberrations(owner, count)
        if (dead.isEmpty()) return
        val position = machine.query(context).value(IntValue.DeathrattleSummonPosition)
        val executor = EffectExecutor(machine)
        for ((offset, original) in dead.withIndex()) {
            if (!executor.hasSummonSpace(owner, machine.work.freeze().boardSize(owner), original.cardId, original.races)) continue
            val id = original.cardId ?: machine.informationValue(
                "death-card:${original.ref}",
                "召唤死亡畸变怪需要原随从卡号"
            )

            fun stat(tag: String) = original.number(tag)
                ?: machine.informationValue("death:${original.ref}:$tag", "需要畸变怪死亡时的 $tag").toIntOrNull()
                ?: throw UnsupportedMechanic("死亡随从的 $tag 必须是整数")

            val minion = executor.create(id, owner)
            val stats = mapOf("ATK" to stat("ATK"), "HEALTH" to stat("HEALTH"))
            machine.work.replace(minion)
            executor.assignStats(minion.ref, EnchantmentDefinition("BGFYM_011e"), context.source, stats)
            executor.place(machine.work.entity(minion.ref), owner, position + offset, emitSummon = true)
        }
    }

    fun returnToSleep(machine: ResolutionMachine, context: AbilityContext, deaths: Int) {
        val sigils = machine.work.zone(context.controllerId, "SECRET").filter { it.cardId == "BG_OldGod" }
        if (sigils.isEmpty()) return
        val sigil = sigils.singleOrNull() ?: throw UnsupportedMechanic("同一参战玩家有多个神明印记")
        TavernDeity.reset(machine, sigil, deaths)
    }
}
