package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.SimEntityRef
import club.xiaojiawei.hs.sdk.cards.SimulationState

/**
 * 上锁宝箱的倒计时、开启及战斗结果回写
 * @author 肖嘉威
 * @date 2026/12/2 18:18
 */
internal object TavernLockbox {
    private const val CHEST = "BG36_520t"
    private const val REMAINING = "TAG_SCRIPT_DATA_NUM_1"

    fun advance(machine: ResolutionMachine, context: AbilityContext, turns: Int, gain: (String) -> SimEntityRef?) {
        require(turns > 0)
        val work = machine.work
        val source = work.entity(context.source)
        val hand = work.zone(context.controllerId, "HAND")
        val chests = hand.filter { it.cardId == CHEST }
        val chest = if (source.cardId == CHEST) {
            if (source.zone != "HAND") return
            source
        } else when (chests.size) {
            0 -> {
                gain(CHEST)
                return
            }
            1 -> chests.single()
            else -> {
                val ref = machine.currentEffectInformation("tavern:lockbox:target:${source.ref}",
                    "提供实际加快开启的宝箱引用。候选：${chests.joinToString { it.ref.toString() }}")
                chests.singleOrNull { it.ref.toString() == ref } ?: throw UnsupportedMechanic("所选宝箱不在手中")
            }
        }
        val remaining = chest.number(REMAINING) ?: chest.number("2") ?: machine.number(chest.ref, REMAINING)
        val next = (remaining - turns).coerceAtLeast(0)
        work.set(chest.ref, REMAINING, next)
        if ("2" in chest.tags) work.set(chest.ref, "2", next)
        if (next > 0) return
        work.set(chest.ref, "ZONE", "GRAVEYARD")
        work.set(chest.ref, "ZONE_POSITION", 0)
        work.compact(context.controllerId, "HAND")
        val id = machine.currentEffectInformation("tavern:lockbox:reward:${chest.ref}", "提供宝箱开出的有种族金色随从卡号")
        val reward = machine.rules[id] ?: throw UnsupportedMechanic("宝箱奖励缺少定义：$id")
        if (reward.baseTags["CARDTYPE"] != "MINION" || reward.baseTags["PREMIUM"] != "1" || reward.baseRaces.isNullOrEmpty())
            throw UnsupportedMechanic("宝箱奖励必须是有种族的金色随从")
        val ref = gain(id) ?: return
        work.set(ref, "COST", 0)
        TavernTriples.markGeneratedReward(work, ref)
    }

    fun carry(work: ResolutionState, combat: SimulationState, player: Int) {
        var opened = false
        for (card in work.zone(player, "HAND").filter { it.cardId == CHEST }) {
            val after = combat.tavernCombatEntity(player, card.ref) ?: continue
            val remaining = after.number(REMAINING) ?: after.number("2") ?: continue
            work.set(card.ref, REMAINING, remaining)
            if ("2" in card.tags) work.set(card.ref, "2", remaining)
            if (remaining == 0 && after.zone == "GRAVEYARD") {
                opened = true
                work.set(card.ref, "ZONE", "GRAVEYARD")
                work.set(card.ref, "ZONE_POSITION", 0)
            }
        }
        if (opened) work.compact(player, "HAND")
    }
}
