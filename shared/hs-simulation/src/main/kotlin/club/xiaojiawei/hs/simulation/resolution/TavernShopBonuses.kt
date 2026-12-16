package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆随从当前与后续上架时的整局属性加成
 * @author 肖嘉威
 * @date 2026/11/22 16:04
 */
internal object TavernShopBonuses {
    private val elemental = CardRaceEnum.ELEMENTAL
    private val trackers = mapOf(
        "BG_ShopBuff" to null, "BG25_041e" to null, "BG28_886e2" to null, "BG31_842pe" to null,
        "BG29_873e" to null, "BG29_877e" to null, "BG_ShopBuff_Elemental" to elemental,
        "BGS_104pe" to elemental, "BG21_020pe" to elemental, "BG26_162pe" to elemental,
        "BG28_707e" to elemental, "BG30_MagicItem_544pe" to elemental, "BG31_815pe" to elemental,
        "BG32_814pe" to elemental, "BG32_843pe" to elemental, "BG34_855pe" to elemental,
    )
    private val zero = TavernShopBuff(0, 0)

    fun importsTracker(entity: EntitySnapshot, snapshot: GameSnapshot, player: Int) =
        entity.cardId in trackers && entity.zone == ZoneEnum.PLAY && entity.cardType == CardTypeEnum.ENCHANTMENT &&
                entity.controllerId == player && entity.attachedEntityId != null && entity.attachedEntityId == snapshot.player(player).entity?.id

    fun imported(snapshot: GameSnapshot, player: Int): Map<CardRaceEnum?, TavernShopBuff?> =
        snapshot.entities.values.filter { importsTracker(it, snapshot, player) }.associate { trackers[it.cardId] to null }

    private fun total(machine: ResolutionMachine, race: CardRaceEnum?): TavernShopBuff {
        val recruit = requireNotNull(machine.work.recruit)
        if (race !in recruit.shopBuffs) return zero
        recruit.shopBuffs[race]?.let { return it }
        val group = race?.name ?: "ALL_MINIONS"
        val values = machine.informationValue("tavern:shop-stats:${recruit.playerId}:$group",
            "需要导入时 $group 这一项累计酒馆加成的攻击力/生命值，种族项仅填该种族独有的加成").split('/')
        val stats = values.mapNotNull { it.trim().toIntOrNull()?.takeIf { amount -> amount >= 0 } }
        if (values.size != 2 || stats.size != 2) throw UnsupportedMechanic("酒馆累计加成需要两个非负整数，例如 3/5")
        return TavernShopBuff(stats[0], stats[1]).also {
            machine.work.recruit = recruit.copy(shopBuffs = recruit.shopBuffs + (race to it))
        }
    }

    fun increase(machine: ResolutionMachine, context: AbilityContext, race: CardRaceEnum?, gain: TavernShopBuff) {
        val work = machine.work
        val recruit = work.recruit
        if (recruit?.playerId != context.controllerId) throw UnsupportedMechanic("酒馆商品加成需要己方招募阶段")
        if (gain == zero) return
        val previous = total(machine, race)
        val updated = TavernShopBuff(Math.addExact(previous.attack, gain.attack), Math.addExact(previous.health, gain.health))
        work.recruit = recruit.copy(shopBuffs = recruit.shopBuffs + (race to updated))
        val query = machine.query(context)
        for (product in TavernShop.goods(work.freeze(), recruit)) {
            if (product.tags["CARDTYPE"] == "MINION" && (race == null || query.matches(RuleCondition.HasRace(EntitySelector.Ref(product.ref), race))))
                enchant(machine, product.ref, context.source, gain)
        }
    }

    fun stock(machine: ResolutionMachine, ref: SimEntityRef, observedTags: Set<String>) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        if (recruit.shopBuffs.isEmpty() || work.entity(ref).tags["CARDTYPE"] != "MINION") return
        val player = requireNotNull(work.freeze().player(recruit.playerId)).ref
        val query = machine.query(AbilityContext(work.freeze(), player, recruit.playerId))
        var attack = 0
        var health = 0
        for (race in recruit.shopBuffs.keys) {
            if (race != null && !query.matches(RuleCondition.HasRace(EntitySelector.Ref(ref), race))) continue
            val buff = total(machine, race)
            attack = Math.addExact(attack, buff.attack)
            health = Math.addExact(health, buff.health)
        }
        if ("ATK" in observedTags) work.set(ref, "ATK", Math.subtractExact(machine.number(ref, "ATK"), attack))
        if ("HEALTH" in observedTags) work.set(ref, "HEALTH", Math.subtractExact(machine.number(ref, "HEALTH"), health))
        enchant(machine, ref, player, TavernShopBuff(attack, health))
    }

    private fun enchant(machine: ResolutionMachine, ref: SimEntityRef, source: SimEntityRef, gain: TavernShopBuff) {
        if (gain == zero) return
        val stats = buildMap {
            if (gain.attack != 0) put("ATK", gain.attack)
            if (gain.health != 0) put("HEALTH", gain.health)
        }
        EffectExecutor(machine).enchant(ref, EnchantmentDefinition("tavern-shop-stats", stats), source)
    }
}
