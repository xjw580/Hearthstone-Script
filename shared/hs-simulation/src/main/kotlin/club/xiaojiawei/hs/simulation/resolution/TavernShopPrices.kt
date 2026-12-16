package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.RecruitState
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 还原上架与变形商品在持续费用光环之外的购买价格
 * @author 肖嘉威
 * @date 2026/12/2 18:11
 */
internal object TavernShopPrices {
    fun stock(machine: ResolutionMachine, recruit: RecruitState, prices: Map<SimEntityRef, TavernOffer>) {
        if (prices.isEmpty()) return
        val work = machine.work
        val previous = work.auraContributions.filter { it.target in prices && "COST" in it.modifiers }.groupBy { it.target }
        val observed = prices.filterValues { it.observedCost }.keys
        val next = if (observed.isEmpty()) emptyMap() else
            AuraResolver.contributions(work.freeze().copy(recruit = recruit), machine.options.skipUnsupported, "COST")
                .filter { it.target in observed }.groupBy { it.target }
        for ((button, offer) in prices) {
            val oldAura = previous[button].orEmpty().sumOf { it.modifiers.getValue("COST") }
            val newAura = next[button].orEmpty().sumOf { it.modifiers.getValue("COST") }
            val base = if (offer.observedCost && offer.cost == 0 && newAura < 0) {
                machine.currentEffectInformation("tavern:cost-before-aura:$button", "需要零费商品 ${offer.cardId} 在持续折扣前的购买费用")
                    .toIntOrNull()?.takeIf { it >= 0 && it.toLong() + newAura <= 0L }
                    ?: throw UnsupportedMechanic("折扣前的购买费用与观察到的零费不符")
            } else Math.subtractExact(offer.cost, newAura)
            if (base < 0) throw UnsupportedMechanic("商品价格与生效的费用光环不符")
            work.set(button, "COST", Math.addExact(base, oldAura))
        }
    }
}
