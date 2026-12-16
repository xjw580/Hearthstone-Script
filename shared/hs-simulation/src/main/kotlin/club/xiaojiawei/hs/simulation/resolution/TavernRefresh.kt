package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆刷新与新商品上架
 * @author 肖嘉威
 * @date 2026/11/21 14:27
 */
internal object TavernRefresh {
    const val addPrefix = "tavern:add:offer:"
    const val requestPrefix = "tavern:refresh:offers:"
    private val buyButtons = setOf(BattlegroundsActions.ButtonKindEnum.BUY_MINION, BattlegroundsActions.ButtonKindEnum.BUY_SPELL)
    private val offerTags = setOf("ATK", "HEALTH", "BACON_SELL_VALUE", "BACON_COSTS_HEALTH_TO_BUY",
        "BACON_TRIPLE_CANDIDATE", "BACON_TRIPLED_BASE_MINION_ID", "TAUNT", "DIVINE_SHIELD", "WINDFURY",
        "MEGA_WINDFURY", "STEALTH", "REBORN", "VENOMOUS", "POISONOUS", "FROZEN", "KEYWORD_RESILIENT")

    private const val freeRefreshTag = "BACON_FREE_REFRESH_COUNT"
    private const val freeRefreshTracker = "Bacon_Free_Refresh_Player_Ench"

    fun importsTracker(entity: EntitySnapshot, snapshot: GameSnapshot, recruit: RecruitState): Boolean {
        if (entity.cardId != freeRefreshTracker || entity.controllerId != recruit.playerId) return false
        val attached = snapshot.entities[entity.attachedEntityId] ?: return false
        return attached.tags["CARDTYPE"] == "PLAYER" && attached.intTag("PLAYER_ID") == recruit.playerId
    }

    fun grant(work: ResolutionState, playerId: Int, count: Int) {
        if (work.recruit?.playerId != playerId || count < 0) throw UnsupportedMechanic("免费刷新需要己方招募阶段和非负次数")
        if (count == 0) return
        val button = work.zone(playerId, "PLAY").singleOrNull {
            BattlegroundsActions.buttonKind(it.cardId) == BattlegroundsActions.ButtonKindEnum.REFRESH
        } ?: throw UnsupportedMechanic("缺少唯一的己方刷新按钮")
        val remaining = Math.addExact(freeRefreshes(work, playerId, button), count)
        setFreeRefreshes(work, playerId, button, remaining)
        work.set(button.ref, "COST", 0)
    }

    private fun tracker(work: ResolutionState, playerId: Int): SimEntity? {
        val recruit = requireNotNull(work.recruit)
        val player = work.entities.values.singleOrNull { it.tags["CARDTYPE"] == "PLAYER" && it.number("PLAYER_ID") == playerId }
            ?: return null
        return work.zone(playerId, "PLAY").singleOrNull {
            it.cardId == freeRefreshTracker && it.number("ATTACHED") == recruit.actionId(player.ref)
        }
    }

    private fun freeRefreshes(work: ResolutionState, playerId: Int, button: SimEntity): Int {
        fun stored(entity: SimEntity) = entity.number(freeRefreshTag) ?: entity.number("4536")
        return stored(button) ?: tracker(work, playerId)?.let(::stored) ?: 0
    }

    private fun setFreeRefreshes(work: ResolutionState, playerId: Int, button: SimEntity, count: Int) {
        for (entity in listOfNotNull(button, tracker(work, playerId))) {
            work.set(entity.ref, freeRefreshTag, count)
            if ("4536" in entity.tags) work.set(entity.ref, "4536", count)
        }
    }

    private fun supplied(machine: ResolutionMachine, key: String, manual: Boolean, newTurn: Boolean,
                         trackHelpfulStock: Boolean): TavernStock {
        val prices = when {
            manual -> "请提供下次刷新费用 nextRefreshCost。"
            newTurn -> "仅列出本轮新上架的商品。"
            else -> "购买费用须包含额外酒馆法术的减价。"
        }
        val inventory = if (trackHelpfulStock) "每件商品须提供 N.poolCards，按占用副本列出逗号分隔的卡池卡号，直接生成的商品留空。" else ""
        val fields = machine.offerFields(key,
            "请提供刷新后的商品数 count。按站位从 1 起提供 N.cardId 和购买费用 N.cost。$prices" +
                "商品属性与基础规则不同请提供 N.标签，可用标签为 ${offerTags.joinToString()}。$inventory")
        val remaining = fields.toMutableMap()
        fun amount(key: String): Int = remaining.remove(key)?.toIntOrNull()?.takeIf { it >= 0 }
            ?: throw UnsupportedMechanic("刷新结果的 $key 必须为非负整数")
        val count = amount("count")
        val nextRefreshCost = if (manual) amount("nextRefreshCost") else null
        if (!manual && count > 7) throw UnsupportedMechanic("刷新后的商品数超过酒馆容量")
        if (count > remaining.size / 2) throw UnsupportedMechanic("刷新结果缺少商品编号或购买费用")
        val offers = (1..count).map { position ->
            val cardId = remaining.remove("$position.cardId") ?: throw UnsupportedMechanic("刷新结果缺少第 ${position} 个商品编号")
            val cost = amount("$position.cost")
            val attributes = buildMap {
                for (tag in offerTags) if ("$position.$tag" in remaining) put(tag, amount("$position.$tag"))
            }
            val poolCards = if (!trackHelpfulStock) null else {
                val cards = remaining.remove("$position.poolCards") ?: throw UnsupportedMechanic("有用的刷新缺少商品占用的卡池副本")
                if (cards.isBlank()) emptyList() else cards.split(',').map(String::trim).also { ids ->
                    if (ids.any { it != cardId && machine.rules[it]?.tavernGoldenCardId != cardId })
                        throw UnsupportedMechanic("刷新商品的卡池副本与其卡号不匹配")
                }
            }
            TavernOffer(cardId, cost, attributes, attributes.keys, observedCost = true, poolCards = poolCards)
        }
        if (remaining.isNotEmpty()) throw UnsupportedMechanic("刷新结果包含无法恢复的字段：${remaining.keys.joinToString()}")
        return TavernStock(offers, nextRefreshCost)
    }

    fun resolve(machine: ResolutionMachine, button: SimEntity, recruit: RecruitState) {
        val work = machine.work
        val price = replaceStock(machine, recruit, button.ref, null)
        val free = freeRefreshes(work, recruit.playerId, button)
        if (free > 0) setFreeRefreshes(work, recruit.playerId, button, free - 1)
        work.set(button.ref, "COST", if (free > 1) 0 else requireNotNull(price))
    }

    fun fromEffect(machine: ResolutionMachine, context: AbilityContext, effect: Effect.RefreshTavern) {
        val recruit = machine.work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("刷新酒馆需要己方招募阶段")
        replaceStock(machine, recruit, context.source, effect)
    }

    fun startRecruit(machine: ResolutionMachine, recruit: RecruitState, player: SimEntityRef) {
        replaceStock(machine, recruit, player, null, newTurn = true)
        machine.work.zone(recruit.playerId, "PLAY").filter {
            BattlegroundsActions.buttonKind(it.cardId) == BattlegroundsActions.ButtonKindEnum.FREEZE
        }.forEach { machine.work.set(it.ref, "TAG_SCRIPT_DATA_NUM_1", 0) }
    }

    private fun replaceStock(machine: ResolutionMachine, recruit: RecruitState, source: SimEntityRef, effect: Effect.RefreshTavern?,
                             newTurn: Boolean = false): Int? {
        val work = machine.work
        val oldButtons = work.zone(recruit.playerId, "PLAY").filter { BattlegroundsActions.buttonKind(it.cardId) in buyButtons }
        val oldOffers = TavernShop.goods(work.freeze(), recruit)
        val (retained, replaced) = oldOffers.partition { newTurn && (it.number("FROZEN") ?: 0) > 0 }
        val retainedIds = retained.map { recruit.actionId(it.ref) }.toSet()
        val bindings = recruit.buyButtons.filterKeys { it in retainedIds }
        val oldRefs = replaced.map { it.ref }
        val food = TavernDemonFodder.advance(work, recruit.playerId)
        val feed = food > 0 && TavernDemonFodder.demons(machine, recruit).isNotEmpty()
        val helpful = !newTurn && work.freeze().player(recruit.playerId)?.enchantments?.any {
            it.definition.id == "tavern-helpful-refresh"
        } == true
        val drawn = if (helpful) null else TavernPoolDraw.draw(machine, recruit, oldRefs, effect, retained, if (feed) 0 else food)
        val stock = drawn ?: run {
            val key = if (effect == null) requestPrefix + source else machine.currentOfferKey(source, requestPrefix)
            val actual = supplied(machine, key, effect == null && !newTurn, newTurn, helpful && recruit.pool != null)
            if (newTurn && retained.size + actual.offers.size > 7) throw UnsupportedMechanic("冻结商品及新上架商品超过酒馆容量")
            if (!helpful && !newTurn && effect == null || recruit.pool == null) actual else {
                val released = recruit.pool!!.release(oldRefs)
                val available = released.available.toMutableMap()
                val cards = actual.offers.filterNot { TavernDemonFodder.isFood(it.cardId) || TavernTrade.isBounty(it.cardId) }
                    .flatMap { it.poolCards ?: listOf(it.cardId) }
                val accounted = cards.all { id ->
                    val left = available[id] ?: 0
                    if (left > 0) available[id] = left - 1
                    left > 0
                }
                if ((newTurn || helpful) && !accounted) throw UnsupportedMechanic("新上架商品超出已知酒馆卡池库存")
                if (accounted) actual.copy(pool = released.withInventory(available, released.reservations)) else actual
            }
        }
        val removed = mapOf("ZONE" to "REMOVEDFROMGAME", "ZONE_POSITION" to "0")
        replaced.forEach { work.replace(it.copy(tags = it.tags + removed + mapOf("FROZEN" to "0", "HAS_DRAG_TO_BUY" to "0"))) }
        oldButtons.filterNot { recruit.actionId(it.ref) in bindings.values || it.number("2442") in retainedIds }
            .forEach { work.replace(it.copy(tags = it.tags + removed + ("2442" to "0"))) }
        retained.forEachIndexed { index, entity ->
            work.replace(entity.copy(tags = entity.tags + mapOf("FROZEN" to "0", "ZONE_POSITION" to (index + 1).toString())))
        }

        work.recruit = placeOffers(machine, recruit.copy(buyButtons = bindings, pool = stock.pool),
            source, stock.offers, retained.size, oldButtons)
        if (feed) TavernDemonFodder.feedScheduled(machine, source, food)
        return stock.nextRefreshCost
    }

    fun addMatchingMinion(machine: ResolutionMachine, context: AbilityContext, ref: SimEntityRef) {
        val work = machine.work
        val recruit = work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("上架随从需要己方招募阶段")
        val selected = work.entity(ref)
        if (selected.zone != "PLAY" || selected.tags["CARDTYPE"] != "MINION" ||
            selected.controllerId !in setOf(recruit.playerId, recruit.shopkeeperId)) return
        val races = machine.query(context).tavernMinionRaces(ref)
        addMinion(machine, context, recruit, races)
    }

    fun refillMinion(machine: ResolutionMachine, context: AbilityContext, recruit: RecruitState, position: Int) {
        addMinion(machine, context, recruit, null, position)
    }

    private fun addMinion(machine: ResolutionMachine, context: AbilityContext, recruit: RecruitState,
                          races: Set<CardRaceEnum>?, position: Int? = null) {
        val work = machine.work
        val shop = TavernShop.goods(work.freeze(), recruit)
        if (shop.size >= 7) return
        if (shop.map { it.position } != (1..shop.size).toList()) throw UnsupportedMechanic("酒馆商品需要连续且唯一的站位")
        val query = machine.query(context)
        val tier = query.value(IntValue.CurrentTavernTier)
        val key = machine.currentOfferKey(context.source)
        val pool = recruit.pool
        val bountyTier = TavernTrade.bountyTier(machine, recruit.playerId)
        val offer = if (pool == null) {
            val fields = machine.offerFields(key, "提供新增商品的 cardId、购买 cost 及非印刷属性；未上架时 cardId 留空")
            val id = fields["cardId"] ?: throw UnsupportedMechanic("新增商品缺少 cardId")
            if (id.isEmpty() && fields.size == 1) return
            val rule = machine.rules[id] ?: throw UnsupportedMechanic("新增商品缺少卡牌定义：$id")
            val printed = rule.baseTags["TECH_LEVEL"]?.toIntOrNull() ?: throw UnsupportedMechanic("新增商品缺少酒馆等级：$id")
            val replacement = bountyTier > 0 && TavernTrade.isBounty(id)
            if (!replacement && (printed !in 1..tier || printed <= bountyTier || !TavernPoolDraw.matchesType(rule, races.orEmpty())))
                throw UnsupportedMechanic("新增商品不符合随从类型或等级：$id")
            val cost = fields["cost"]?.toIntOrNull()?.takeIf { it >= 0 } ?: throw UnsupportedMechanic("新增商品缺少有效购买费用")
            val tags = (fields - "cardId" - "cost").mapValues { (tag, value) ->
                value.toIntOrNull() ?: throw UnsupportedMechanic("商品属性 $tag 需要整数")
            }
            TavernOffer(id, cost, tags, tags.keys, observedCost = true)
        } else TavernPoolDraw.matchingPoolOffer(machine, key, pool, tier, races) ?: return
        val replaced = pool != null && pool.cards.getValue(offer.cardId).tier <= bountyTier
        val actual = if (replaced) TavernTrade.bounty(machine) else offer
        val updatedPool = if (replaced) pool else pool?.withInventory(pool.available + (offer.cardId to pool.available.getValue(offer.cardId) - 1), pool.reservations)
        val buttons = work.zone(recruit.playerId, "PLAY").filter { BattlegroundsActions.buttonKind(it.cardId) in buyButtons }
        work.recruit = placeOffers(machine, recruit.copy(pool = updatedPool), context.source, listOf(actual), shop.size, buttons)
        if (position != null && position <= shop.size) {
            val last = TavernShop.goods(work.freeze(), requireNotNull(work.recruit)).last()
            for (previous in shop.drop(position - 1)) work.set(previous.ref, "ZONE_POSITION", requireNotNull(previous.position) + 1)
            work.set(last.ref, "ZONE_POSITION", position)
        }
    }

    fun offerAttributes(offer: TavernOffer): Map<String, String> {
        if (offer.tags.any { (tag, value) -> tag !in offerTags || value < 0 || tag == "HEALTH" && value == 0 })
            throw UnsupportedMechanic("商品的属性无法恢复：${offer.cardId}")
        return offer.tags.mapValues { it.value.toString() }
    }

    fun addButton(work: ResolutionState, recruit: RecruitState, buttonId: String, type: String, offerId: Int,
                          cost: Int): SimEntityRef {
        val button = work.newReference()
        work.replace(SimEntity(button, buttonId, mapOf("CARDTYPE" to type, "COST" to cost.toString(),
            "CONTROLLER" to recruit.playerId.toString(), "ZONE" to "PLAY", "ZONE_POSITION" to "0", "2442" to offerId.toString())))
        return button
    }

    private fun placeOffers(machine: ResolutionMachine, recruit: RecruitState, creator: SimEntityRef,
                            offers: List<TavernOffer>, offset: Int, oldButtons: List<SimEntity>): RecruitState {
        val work = machine.work
        val pool = recruit.pool
        val reservations = pool?.reservations?.toMutableMap()
        val prices = mutableMapOf<SimEntityRef, TavernOffer>()
        val bindings = buildMap {
            putAll(recruit.buyButtons)
            for ((index, offer) in offers.withIndex()) {
                val (cardId, cost) = offer
                val rule = machine.rules[cardId] ?: throw UnsupportedMechanic("刷新商品缺少卡牌定义：$cardId")
                val buttonId = when (rule.baseTags["CARDTYPE"]) {
                    "MINION" -> "TB_BaconShop_DragBuy"
                    "BATTLEGROUND_SPELL" -> "TB_BaconShop_DragBuy_Spell"
                    else -> throw UnsupportedMechanic("酒馆无法上架该类型的商品：$cardId")
                }
                val ref = work.newReference()
                val attributes = offerAttributes(offer)
                val shopTags = EffectExecutor.generatedDefaults + rule.baseTags + ("FROZEN" to "0") + attributes + mapOf(
                    "CONTROLLER" to recruit.shopkeeperId.toString(), "CREATOR" to recruit.actionId(creator).toString(),
                    "ZONE" to "PLAY", "ZONE_POSITION" to (offset + index + 1).toString(), "HAS_DRAG_TO_BUY" to "1")
                val unknownKeywords = attributes.keys.intersect(AuraResolver.sourceTrackedKeywords).filterTo(mutableSetOf()) {
                    attributes[it] != rule.baseTags.getOrDefault(it, "0") && attributes[it] != "0"
                }
                work.replace(SimEntity(ref, cardId, shopTags, work.instantiate(ref, rule.abilities),
                    races = rule.baseRaces, unknownKeywordOrigins = unknownKeywords))
                TavernShopBonuses.stock(machine, ref, offer.observedTags)
                val type = oldButtons.firstOrNull { it.cardId == buttonId }?.tags?.get("CARDTYPE")
                    ?: "MOVE_MINION_HOVER_TARGET"
                val offerId = recruit.actionId(ref)
                val button = addButton(work, recruit, buttonId, type, offerId, cost)
                put(offerId, recruit.actionId(button))
                prices[button] = offer
                if (!TavernDemonFodder.isFood(cardId) && !TavernTrade.isBounty(cardId)) {
                    val copies = offer.poolCards ?: listOf(cardId)
                    if (copies.isNotEmpty()) reservations?.put(ref, copies)
                }
            }
        }
        val updated = recruit.copy(buyButtons = bindings, pool = pool?.withInventory(pool.available, requireNotNull(reservations)),
            shopBuffs = requireNotNull(work.recruit).shopBuffs)
        TavernShopPrices.stock(machine, updated, prices)
        return updated
    }
}
