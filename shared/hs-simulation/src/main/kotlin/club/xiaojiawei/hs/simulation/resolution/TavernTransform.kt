package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆商品的同等级变形
 * @author 肖嘉威
 * @date 2026/11/22 04:55
 */
internal object TavernTransform {
    const val requestPrefix = "tavern:transform:offer:"

    fun resolve(machine: ResolutionMachine, context: AbilityContext, ref: SimEntityRef) {
        val work = machine.work
        val recruit = work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("变形商品需要己方招募阶段")
        val source = work.entity(ref)
        if (source.zone != "PLAY" || source.tags["CARDTYPE"] != "MINION" ||
            source.controllerId !in setOf(recruit.playerId, recruit.shopkeeperId)
        ) return
        val minions = TavernShop.goods(work.freeze(), recruit).filter { it.tags["CARDTYPE"] == "MINION" }
        if (minions.isEmpty()) return
        val races = machine.query(context).tavernMinionRaces(ref)
        val tiers = minions.associate { product ->
            val tier = product.number("TECH_LEVEL") ?: machine.rules.find(product.cardId)?.baseTags?.get("TECH_LEVEL")
                ?.toIntOrNull()
            ?: machine.number(product.ref, "TECH_LEVEL")
            if (tier <= 0) throw UnsupportedMechanic("需要被变形商品的原有酒馆等级")
            product.ref to tier
        }
        val pool = recruit.pool
        val needsOffers = pool == null || races.size != 1 || CardRaceEnum.ALL in races || minions.any { product ->
            pool.reservations[product.ref].orEmpty().any { id ->
                pool.cards.getValue(id).tier in tiers.values && machine.rules[id]?.let {
                    TavernPoolDraw.matchesType(
                        it,
                        races
                    )
                } != false
            }
        }
        val replacements = linkedMapOf<SimEntityRef, TavernOffer>()
        var remaining = pool
        for (product in minions) {
            val key = machine.currentOfferKey(product.ref, requestPrefix)
            val tier = tiers.getValue(product.ref)
            val offer = if (needsOffers) observedTransform(machine, key, tier, races, pool) else
                TavernPoolDraw.matchingPoolOffer(machine, key, requireNotNull(remaining), tier, races, tier)
            if (offer == null) continue
            val frozen = if (product.number("FROZEN") == 1 && "FROZEN" !in offer.tags) {
                machine.currentEffectInformation(
                    "tavern:transform:frozen:${product.ref}",
                    "需要变形后商品的实际冻结状态：1 或 0"
                )
                    .toIntOrNull()?.takeIf { it in 0..1 } ?: throw UnsupportedMechanic("商品冻结状态必须为 0 或 1")
            } else offer.tags["FROZEN"] ?: 0
            replacements[product.ref] = offer.copy(tags = offer.tags + ("FROZEN" to frozen))
            if (!needsOffers) remaining = requireNotNull(remaining).let {
                it.withInventory(
                    it.available + (offer.cardId to it.available.getValue(offer.cardId) - 1),
                    it.reservations
                )
            }
        }
        val inventory =
            pool?.let { TavernPoolDraw.replaceOffers(it, replacements.mapValues { entry -> entry.value.cardId }) }
        val bindings = recruit.buyButtons.toMutableMap()
        val prices = mutableMapOf<SimEntityRef, TavernOffer>()
        val executor = EffectExecutor(machine)
        for ((product, offer) in replacements) {
            val id = recruit.actionId(product)
            if (work.entities.values.any { it.zone == "PLAY" && it.tags["CARDTYPE"] == "ENCHANTMENT" && it.number("ATTACHED") == id })
                throw UnsupportedMechanic("变形商品需要先恢复附魔实例及来源")
            val attributes = TavernRefresh.offerAttributes(offer) + mapOf(
                "HAS_DRAG_TO_BUY" to "1", "DORMANT" to "0", "UNTOUCHABLE" to "0",
                "TECH_LEVEL" to tiers.getValue(product).toString()
            )
            executor.transform(product, offer.cardId, context, attributes)
            TavernShopBonuses.stock(machine, product, offer.observedTags)
            val buttonRef = bindings[id]?.let(recruit::reference)
            if (buttonRef == null) {
                val button = TavernRefresh.addButton(
                    work,
                    recruit,
                    "TB_BaconShop_DragBuy",
                    "MOVE_MINION_HOVER_TARGET",
                    id,
                    offer.cost
                )
                bindings[id] = recruit.actionId(button)
                prices[button] = offer
            } else {
                work.set(buttonRef, "COST", offer.cost)
                prices[buttonRef] = offer
                work.set(buttonRef, "BACON_COSTS_HEALTH_TO_BUY", offer.tags["BACON_COSTS_HEALTH_TO_BUY"] ?: 0)
            }
        }
        val updated = requireNotNull(work.recruit).copy(pool = inventory, buyButtons = bindings)
        TavernShopPrices.stock(machine, updated, prices)
        work.recruit = updated
    }

    private fun observedTransform(
        machine: ResolutionMachine,
        key: String,
        tier: Int,
        races: Set<CardRaceEnum>,
        pool: TavernPool?
    ): TavernOffer? {
        val fields =
            machine.offerFields(key, "提供该位置实际变形后的 cardId、购买 cost 和非印刷属性；未变形时 cardId 留空")
        val id = fields["cardId"] ?: throw UnsupportedMechanic("变形结果缺少 cardId")
        if (id.isEmpty() && fields.size == 1) return null
        val rule = machine.rules[id] ?: throw UnsupportedMechanic("变形商品缺少卡牌定义：$id")
        val entry = pool?.cards?.get(id)
        if (pool != null && entry == null || (entry?.tier ?: rule.baseTags["TECH_LEVEL"]?.toIntOrNull()) != tier ||
            !TavernPoolDraw.matchesType(rule, races)
        ) throw UnsupportedMechanic("实际变形结果不符合当前卡池、原等级或所选类型：$id")
        val cost = if ("cost" in fields) fields.getValue("cost").toIntOrNull() else entry?.cost
        if (cost == null || cost < 0) throw UnsupportedMechanic("变形商品需要有效购买费用")
        val tags = (fields - "cardId" - "cost").mapValues { (tag, value) ->
            value.toIntOrNull() ?: throw UnsupportedMechanic("变形商品属性 $tag 需要整数")
        }
        return TavernOffer(id, cost, entry?.tags.orEmpty() + tags, tags.keys, observedCost = "cost" in fields)
    }
}
