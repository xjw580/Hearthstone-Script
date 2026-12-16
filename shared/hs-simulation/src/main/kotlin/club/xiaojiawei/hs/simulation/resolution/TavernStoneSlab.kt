package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EnchantmentDefinition
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 石器时代顽石对下一次购买的随从属性加成
 * @author 肖嘉威
 * @date 2026/12/2 18:47
 */
internal object TavernStoneSlab {
    private const val tracker = "BG34_950pe"
    private const val attack = "TAG_SCRIPT_DATA_NUM_1"
    private const val health = "TAG_SCRIPT_DATA_NUM_2"
    private const val factor = "TAG_SCRIPT_DATA_NUM_3"

    fun isTracker(entity: EntitySnapshot, snapshot: GameSnapshot, owner: Int): Boolean =
        entity.cardId == tracker && entity.cardType == CardTypeEnum.ENCHANTMENT && entity.zone == ZoneEnum.PLAY &&
                entity.controllerId == owner && entity.attachedEntityId == snapshot.player(owner).entity?.id

    fun prepare(machine: ResolutionMachine, context: AbilityContext, atk: Int, hp: Int, multiplier: Int) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val owner = requireNotNull(work.freeze().player(context.controllerId))
        work.replace(
            SimEntity(
                work.newReference(), tracker, mapOf(
                    "CARDTYPE" to "ENCHANTMENT",
                    "ZONE" to "PLAY",
                    "ZONE_POSITION" to "0",
                    "CONTROLLER" to context.controllerId.toString(),
                    "ATTACHED" to recruit.actionId(owner.ref).toString(),
                    "CREATOR" to recruit.actionId(context.source).toString(),
                    attack to atk.toString(),
                    health to hp.toString(),
                    factor to multiplier.toString(),
                )
            )
        )
    }

    fun apply(machine: ResolutionMachine, target: SimEntityRef, buyer: SimEntityRef) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val trackers = work.zone(recruit.playerId, "PLAY")
            .filter { it.cardId == tracker && it.number("ATTACHED") == recruit.actionId(buyer) }
        for (effect in trackers) {
            val creator = effect.number("CREATOR")?.let(recruit::reference)?.let(work.entities::get)
            val recorded = effect.number(factor) ?: effect.number("2889")
            val multiplier = recorded?.takeIf { it != 0 } ?: machine.rules.find(creator?.cardId)?.abilities
                ?.flatMap { it.program.effects }?.filterIsInstance<Effect.BuffNextPurchasedMinion>()
                ?.singleOrNull()?.multiplier ?: machine.number(effect.ref, factor)
            if (multiplier <= 0) throw UnsupportedMechanic("顽石购买附魔缺少有效的属性倍数")
            fun bonus(current: Int, amount: Int): Int {
                return Math.subtractExact(Math.multiplyExact(Math.addExact(current, amount), multiplier), current)
            }

            val currentHealth = Math.subtractExact(machine.number(target, "HEALTH"), machine.number(target, "DAMAGE"))
            val stats = mapOf(
                "ATK" to bonus(machine.number(target, "ATK"), effect.number("2") ?: machine.number(effect.ref, attack)),
                "HEALTH" to bonus(currentHealth, effect.number("3") ?: machine.number(effect.ref, health))
            )
            EffectExecutor(machine).enchant(target, EnchantmentDefinition("stone-age-slab", stats), effect.ref)
            work.set(effect.ref, "ZONE", "REMOVEDFROMGAME")
        }
    }

    fun expire(work: ResolutionState) {
        val recruit = work.recruit ?: return
        for (effect in work.zone(recruit.playerId, "PLAY").filter { it.cardId == tracker })
            work.set(effect.ref, "ZONE", "REMOVEDFROMGAME")
    }
}
