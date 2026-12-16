package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.BattlegroundsActions.ButtonKindEnum
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆招募阶段的商店交易与按钮结算
 * @author 肖嘉威
 * @date 2026/11/21 14:26
 */
internal object TavernShop {
    private const val nextRecruitGoldTracker = "BG26_135e"
    private val goodsTypes = setOf("MINION", "BATTLEGROUND_SPELL")

    fun importsGoldTracker(entity: EntitySnapshot, snapshot: GameSnapshot, playerId: Int): Boolean =
        entity.cardId == nextRecruitGoldTracker && entity.cardType == CardTypeEnum.ENCHANTMENT &&
                entity.zone == ZoneEnum.PLAY && entity.controllerId == playerId &&
                entity.attachedEntityId != null && entity.attachedEntityId == snapshot.player(playerId).entity?.id

    fun steal(machine: ResolutionMachine, context: AbilityContext, minionsOnly: Boolean = false,
              race: CardRaceEnum? = null, highestTier: Boolean = false) {
        val work = machine.work
        val recruit = work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("偷取酒馆商品需要己方招募阶段")
        val player = work.freeze().player(recruit.playerId) ?: throw RequiredInformation("player:${recruit.playerId}", "缺少招募玩家")
        val handSize = work.zone(recruit.playerId, "HAND").size
        if (handSize >= (player.number("MAXHANDSIZE") ?: 10)) return
        val shop = goods(work.freeze(), recruit)
        val query = machine.query(context)
        val eligible = shop.filter { (!minionsOnly || it.tags["CARDTYPE"] == "MINION") &&
                (race == null || query.matches(RuleCondition.HasRace(EntitySelector.Ref(it.ref), race))) }
        if (eligible.isEmpty()) return
        val candidates = if (highestTier && eligible.size > 1) {
            val byTier = eligible.groupBy { machine.number(it.ref, "TECH_LEVEL") }
            byTier.getValue(byTier.keys.max())
        } else eligible
        val selected = candidates.singleOrNull() ?: candidates[machine.randomOutcome(
            List(candidates.size) { 1.0 }, "随机偷取酒馆商品：${candidates.joinToString { it.cardId.orEmpty() }}")]
        val button = recruit.buyButtons[recruit.actionId(selected.ref)]?.let { work.entities[recruit.reference(it)] }
        moveToHand(machine, recruit, shop, selected, button, handSize + 1)
    }

    fun stealStock(machine: ResolutionMachine, context: AbilityContext) {
        val work = machine.work
        val recruit = work.recruit?.takeIf { it.playerId == context.controllerId }
            ?: throw UnsupportedMechanic("偷取酒馆商品需要己方招募阶段")
        val limit = machine.number(requireNotNull(work.freeze().player(recruit.playerId)).ref, "MAXHANDSIZE")
        for (product in goods(work.freeze(), recruit)) {
            val handSize = work.zone(context.controllerId, "HAND").size
            if (handSize >= limit) break
            val current = requireNotNull(work.recruit)
            val button = current.buyButtons[current.actionId(product.ref)]?.let { work.entities[current.reference(it)] }
            moveToHand(machine, current, goods(work.freeze(), current), work.entity(product.ref), button, handSize + 1)
        }
    }

    fun consume(machine: ResolutionMachine, context: AbilityContext, consumers: List<SimEntityRef>, effect: Effect.ConsumeTavernMinion) {
        val work = machine.work
        val recruit = work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("吞食酒馆商品需要己方招募阶段")
        val eaters = consumers.mapNotNull(work.entities::get).filter {
            it.controllerId == recruit.playerId && it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION"
        }
        if (eaters.isEmpty()) return
        val shop = goods(work.freeze(), recruit)
        val eligible = shop.filter { it.tags["CARDTYPE"] == "MINION" && it.number("DORMANT") != 1 }
        if (eligible.isEmpty()) return
        if (eaters.size > 1) {
            val ordered = if (eligible.size >= eaters.size) eaters.sortedBy { it.position }.map { it.ref }
            else {
                val ids = eaters.map { recruit.actionId(it.ref) }
                val actual = machine.currentEffectInformation("tavern:consume-order:${context.source}",
                    "商品不足以供每个随从吞食。请按实际顺序提供吞食者的编号，用逗号分隔。候选 ${ids.joinToString()}")
                val selected = actual.split(',').map { it.trim().toIntOrNull() }
                if (selected.size != eligible.size || selected.toSet().size != selected.size || selected.any { it !in ids })
                    throw UnsupportedMechanic("吞食者必须从候选中选取，数量须与可吞食的酒馆随从数相同")
                selected.map { recruit.reference(requireNotNull(it)) }
            }
            for (ref in ordered.asReversed()) machine.pushProgram(
                EffectProgram(listOf(effect.copy(consumer = EntitySelector.Ref(ref)))), context)
            return
        }
        val consumer = eaters.single().ref
        fun health(card: SimEntity) = Math.subtractExact(machine.number(card.ref, "HEALTH"), machine.number(card.ref, "DAMAGE"))
        val candidates = if (effect.highestHealth && eligible.size > 1) {
            val byHealth = eligible.groupBy(::health)
            byHealth.getValue(byHealth.keys.max())
        } else eligible
        val food = candidates.singleOrNull() ?: candidates[machine.randomOutcome(
            List(candidates.size) { 1.0 }, "吞食酒馆随从")]
        consumeFood(machine, context, consumer, food, effect.multiplier, false)
    }

    fun consumeFood(machine: ResolutionMachine, context: AbilityContext, consumer: SimEntityRef, food: SimEntity,
                    multiplier: Int, inheritKeywords: Boolean) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val shop = goods(work.freeze(), recruit)
        val stats = buildMap {
            put("ATK", Math.multiplyExact(machine.number(food.ref, "ATK").coerceAtLeast(0), multiplier))
            put("HEALTH", Math.multiplyExact(Math.subtractExact(machine.number(food.ref, "HEALTH"), machine.number(food.ref, "DAMAGE")), multiplier))
            if (inheritKeywords) for (keyword in ResolutionQuery.bonusKeywordTags) {
                if ((food.number(keyword) ?: 0) > 0) put(keyword, 1)
            }
        }
        val id = recruit.actionId(food.ref)
        val button = recruit.buyButtons[id]?.let(recruit::reference)
        if (button != null) {
            work.set(button, "ZONE", "REMOVEDFROMGAME")
            work.set(button, "ZONE_POSITION", 0)
        }
        work.set(food.ref, "ZONE", "REMOVEDFROMGAME")
        work.set(food.ref, "ZONE_POSITION", 0)
        shop.filter { it.ref != food.ref }.forEachIndexed { index, item -> work.set(item.ref, "ZONE_POSITION", index + 1) }
        work.recruit = recruit.copy(buyButtons = recruit.buyButtons - id,
            pool = recruit.pool?.let { it.release(listOf(food.ref)) })
        EffectExecutor(machine).enchant(consumer, EnchantmentDefinition("consume", stats), context.source)
        machine.emit(EventKindEnum.TAVERN_MINION_CONSUMED, consumer, food.ref,
            lastKnown = LastKnownEntity(food, food.position, food.controllerId))
    }

    fun consumeFriendly(machine: ResolutionMachine, context: AbilityContext, effect: Effect.ConsumeFriendlyMinion) {
        val work = machine.work
        val recruit = work.recruit?.takeIf { it.playerId == context.controllerId }
            ?: throw UnsupportedMechanic("吞食战队随从需要己方招募阶段")
        val target = machine.query(context).select(effect.target).singleOrNull() ?: return
        val minion = work.entity(target)
        if (target == context.source || minion.controllerId != recruit.playerId || minion.zone != "PLAY" ||
            minion.tags["CARDTYPE"] != "MINION") return
        val attack = machine.number(target, "ATK").coerceAtLeast(0)
        val health = Math.subtractExact(machine.number(target, "HEALTH"), machine.number(target, "DAMAGE"))
        val stats = mapOf("ATK" to Math.multiplyExact(attack, effect.multiplier),
            "HEALTH" to Math.multiplyExact(health, effect.multiplier))
        work.replace(minion.copy(tags = minion.tags + mapOf("ZONE" to "REMOVEDFROMGAME", "ZONE_POSITION" to "0")))
        work.compact(recruit.playerId, "PLAY")
        recruit.pool?.let { work.recruit = recruit.copy(pool = it.release(listOf(target))) }
        EffectExecutor(machine).enchant(context.source, EnchantmentDefinition("consume", stats), context.source)
        val player = requireNotNull(work.freeze().player(recruit.playerId))
        gainGold(machine, player, effect.gold)
    }

    fun sellForStatsAndKeywords(machine: ResolutionMachine, context: AbilityContext, effect: Effect.SellForStatsAndKeywords) {
        val recruit = machine.work.recruit ?: throw UnsupportedMechanic("出售随从需要招募阶段")
        val recipient = machine.work.entity(context.source)
        val target = machine.query(context).select(effect.target).singleOrNull() ?: return
        val sold = machine.work.entity(target)
        if (target == context.source || recipient.controllerId != recruit.playerId || recipient.zone != "PLAY" ||
            sold.controllerId != recruit.playerId || sold.zone != "PLAY" || sold.tags["CARDTYPE"] != "MINION") return
        val modifiers = buildMap {
            put("ATK", Math.multiplyExact(machine.number(target, "ATK"), effect.multiplier))
            val health = Math.subtractExact(machine.number(target, "HEALTH"), machine.number(target, "DAMAGE"))
            put("HEALTH", Math.multiplyExact(health, effect.multiplier))
            for (keyword in ResolutionQuery.bonusKeywordTags) {
                if ((sold.number(keyword) ?: 0) > 0 && (recipient.number(keyword) ?: 0) == 0) put(keyword, 1)
            }
        }
        resolve(machine, GameAction.Sell(recruit.actionId(target)), recruit)
        EffectExecutor(machine).enchant(context.source, EnchantmentDefinition("sell-for-stats-and-keywords", modifiers), context.source)
    }

    fun supports(action: GameAction) = action is GameAction.Buy || action is GameAction.Sell ||
            action is GameAction.Refresh || action is GameAction.Freeze || action is GameAction.UpgradeTavern

    fun candidates(state: SimulationState, recruit: RecruitState, rules: RuleSet): List<GameAction> {
        val player = state.player(recruit.playerId) ?: return emptyList()
        val gold = gold(player)
        val owned = state.entities.values.filter { it.controllerId == recruit.playerId }
        val shop = goods(state, recruit)
        val buttons = owned.filter { it.zone == "PLAY" && it.number("EXHAUSTED") != 1 }
        val handSize = owned.count { it.zone == "HAND" }
        return buildList {
            for (button in buttons) {
                val id = recruit.actionId(button.ref)
                if (id !in recruit.shopButtons) continue
                when (BattlegroundsActions.buttonKind(button.cardId)) {
                    ButtonKindEnum.SELL -> owned.filter { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" }
                        .forEach { add(GameAction.Sell(recruit.actionId(it.ref))) }
                    ButtonKindEnum.REFRESH -> if (button.affordable(gold)) add(GameAction.Refresh(id))
                    ButtonKindEnum.FREEZE -> if (shop.isNotEmpty()) add(GameAction.Freeze(id))
                    ButtonKindEnum.UPGRADE -> if (button.affordable(gold)) add(GameAction.UpgradeTavern(id))
                    else -> Unit
                }
            }
            if (handSize < (player.number("MAXHANDSIZE") ?: 10)) {
                for (product in shop) {
                    val id = recruit.actionId(product.ref)
                    val button = recruit.buyButtons[id]?.let { state.entity(recruit.reference(it)) } ?: continue
                    if (button !in buttons) continue
                    val buy = GameAction.Buy(id)
                    val affordable = if (healthPurchase(product, button, rules))
                        recruit.actions?.contains(buy) ?: canPayHealth(state, recruit.playerId, button)
                    else button.affordable(gold)
                    if (affordable) add(buy)
                }
            }
        }.distinct()
    }

    fun resolve(machine: ResolutionMachine, action: GameAction, recruit: RecruitState) {
        val work = machine.work
        val player = work.freeze().player(recruit.playerId) ?: throw UnsupportedMechanic("找不到招募玩家")
        fun button(id: Int, kind: ButtonKindEnum): SimEntity {
            val entity = work.entities[recruit.reference(id)]
            if (entity == null || entity.controllerId != recruit.playerId || entity.zone != "PLAY" ||
                BattlegroundsActions.buttonKind(entity.cardId) != kind || entity.number("EXHAUSTED") == 1)
                throw UnsupportedMechanic("酒馆按钮当前不可用")
            return entity
        }
        when (action) {
            is GameAction.Buy -> {
                val state = work.freeze()
                val shop = goods(state, recruit)
                val product = shop.singleOrNull { it.ref == recruit.reference(action.entityId) }
                    ?: throw UnsupportedMechanic("商品不在当前酒馆")
                val kind = if (product.tags["CARDTYPE"] == "MINION") ButtonKindEnum.BUY_MINION else ButtonKindEnum.BUY_SPELL
                val purchase = button(recruit.buyButtons[action.entityId] ?: throw UnsupportedMechanic("商品缺少购买按钮"), kind)
                val hand = work.zone(recruit.playerId, "HAND")
                if (hand.size >= (player.number("MAXHANDSIZE") ?: 10)) throw UnsupportedMechanic("手牌已满")
                if (product.cardId == null) throw RequiredInformation("card:${product.ref}", "需要待购买商品的卡牌身份")
                if (!machine.options.skipUnsupported) {
                    if (machine.rules.find(product.cardId) == null) throw UnsupportedMechanic("商品缺少购买效果规则：${product.cardId}")
                    unsupportedCardIssue(product.cardId, product.ref, machine.rules)?.let { throw UnsupportedCardRule(it) }
                }
                val cost = machine.number(purchase.ref, "COST")
                work.set(product.ref, "BACON_LAST_BUY_PRICE", cost)
                TavernDragonDiscounts.purchase(machine, purchase.ref)
                if (healthPurchase(product, purchase, machine.rules)) {
                    if (cost < 0) throw UnsupportedMechanic("生命值购买费用不能为负数")
                    val hero = hero(state, recruit.playerId)
                    val context = AbilityContext(state, purchase.ref, recruit.playerId)
                    EffectExecutor(machine).damage(listOf(hero.ref), cost, DamageKindEnum.ABILITY, context)
                    machine.purchasePaid(player.ref, product.ref, 0, paidWithHealth = true)
                } else {
                    spend(machine, player, cost)
                    machine.purchasePaid(player.ref, product.ref, cost)
                }
            }
            is GameAction.Sell -> {
                val source = work.entities[recruit.reference(action.entityId)]
                if (source == null || source.zone != "PLAY" || source.controllerId != recruit.playerId ||
                    source.tags["CARDTYPE"] != "MINION") throw UnsupportedMechanic("只能出售己方阵容中的随从")
                val value = source.number("BACON_SELL_VALUE") ?: 1
                if (value < 0) throw UnsupportedMechanic("出售价格不能为负数")
                gainGold(machine, player, value)
                machine.emit(EventKindEnum.MINION_SOLD, player.ref, source.ref,
                    lastKnown = LastKnownEntity(source, source.position, source.controllerId))
                work.replace(source.copy(tags = source.tags + mapOf("ZONE" to "SETASIDE", "ZONE_POSITION" to "0")))
                work.compact(recruit.playerId, "PLAY")
                recruit.pool?.let { work.recruit = recruit.copy(pool = it.release(listOf(source.ref))) }
            }
            is GameAction.Refresh -> {
                val control = button(action.entityId, ButtonKindEnum.REFRESH)
                spend(machine, player, control)
                TavernRefresh.resolve(machine, control, recruit)
            }
            is GameAction.Freeze -> {
                val control = button(action.entityId, ButtonKindEnum.FREEZE)
                val products = goods(work.freeze(), recruit)
                if (products.isEmpty()) throw UnsupportedMechanic("当前酒馆没有可冻结的商品")
                val frozen = if (products.all { it.number("FROZEN") == 1 }) 0 else 1
                products.forEach { work.set(it.ref, "FROZEN", frozen) }
                work.set(control.ref, "TAG_SCRIPT_DATA_NUM_1", frozen)
            }
            is GameAction.UpgradeTavern -> {
                val control = button(action.entityId, ButtonKindEnum.UPGRADE)
                val level = machine.number(player.ref, "PLAYER_TECH_LEVEL") + 1
                if (control.cardId != upgradeId(level)) throw UnsupportedMechanic("升级按钮与当前酒馆等级不符")
                val maximum = machine.number(player.ref, "BACON_MAX_PLAYER_TECH_LEVEL")
                if (level > maximum) throw UnsupportedMechanic("已达到当前酒馆等级上限")
                val hero = work.zone(recruit.playerId, "PLAY").singleOrNull { it.tags["CARDTYPE"] == "HERO" }
                    ?: throw UnsupportedMechanic("酒馆升级需要己方英雄")
                spend(machine, player, control)
                work.set(player.ref, "PLAYER_TECH_LEVEL", level)
                work.set(hero.ref, "PLAYER_TECH_LEVEL", level)
                work.replace(control.copy(tags = control.tags + mapOf("ZONE" to "SETASIDE", "BACON_ACTION_CARD" to "0")))
                if (level < maximum) {
                    val next = level + 1
                    val price = machine.informationValue("tavern:upgrade-cost:$next",
                        "需要升至 ${next} 级的新按钮在当前对局的实际费用").toIntOrNull()
                    if (price == null || price < 0) throw UnsupportedMechanic("升级费用必须是非负整数")
                    val ref = work.newReference()
                    work.replace(SimEntity(ref, upgradeId(next), mapOf("CARDTYPE" to "GAME_MODE_BUTTON",
                        "CONTROLLER" to recruit.playerId.toString(), "ZONE" to "PLAY", "COST" to price.toString(),
                        "TECH_LEVEL" to next.toString(), "BACON_ACTION_CARD" to "1", "GAME_MODE_BUTTON_SLOT" to "3")))
                    work.recruit = recruit.copy(shopButtons = recruit.shopButtons - action.entityId + recruit.actionId(ref))
                } else {
                    work.recruit = recruit.copy(shopButtons = recruit.shopButtons - action.entityId)
                }
            }
            else -> throw UnsupportedMechanic("未实现的酒馆商店动作")
        }
    }

    fun receive(machine: ResolutionMachine, buyer: SimEntityRef, productRef: SimEntityRef, paid: Int) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val shop = goods(work.freeze(), recruit)
        val product = shop.singleOrNull { it.ref == productRef } ?: throw UnsupportedMechanic("购买触发期间商品已离开酒馆")
        val productId = recruit.actionId(product.ref)
        val button = recruit.buyButtons[productId]?.let { work.entity(recruit.reference(it)) }
            ?: throw UnsupportedMechanic("购买触发期间商品的购买按钮已移除")
        val hand = work.zone(recruit.playerId, "HAND")
        if (hand.size >= (work.entity(buyer).number("MAXHANDSIZE") ?: 10))
            throw UnsupportedMechanic("购买触发期间手牌已满")
        if (product.tags["CARDTYPE"] == "MINION") TavernStoneSlab.apply(machine, product.ref, buyer)
        val bought = moveToHand(machine, recruit, shop, work.entity(product.ref), button, hand.size + 1)
        machine.emit(EventKindEnum.TAVERN_CARD_BOUGHT, buyer, product.ref, paid,
            LastKnownEntity(bought, bought.position, bought.controllerId))
    }

    private fun moveToHand(machine: ResolutionMachine, recruit: RecruitState, shop: List<SimEntity>, product: SimEntity,
                           button: SimEntity?, handPosition: Int): SimEntity {
        val work = machine.work
        val spell = product.tags["CARDTYPE"] == "BATTLEGROUND_SPELL"
        val bought = product.copy(tags = product.tags + mapOf(
            "CONTROLLER" to recruit.playerId.toString(), "ZONE" to "HAND", "ZONE_POSITION" to handPosition.toString(),
            "CARDTYPE" to if (spell) "SPELL" else "MINION",
            "FROZEN" to "0", "COST" to "0", "HAS_DRAG_TO_BUY" to "0", "NUM_TURNS_IN_HAND" to "1"
        ))
        work.replace(bought)
        shop.filter { it.ref != product.ref }.forEachIndexed { index, entity -> work.set(entity.ref, "ZONE_POSITION", index + 1) }
        if (button != null) work.replace(button.copy(tags = button.tags + mapOf("ZONE" to "REMOVEDFROMGAME", "ZONE_POSITION" to "0")))
        val pool = recruit.pool
        val afterPurchase = if (pool != null && spell) pool.release(listOf(product.ref)) else pool
        work.recruit = recruit.copy(buyButtons = recruit.buyButtons - recruit.actionId(product.ref), pool = afterPurchase)
        retainAuras(machine, product.ref, product.ref)
        val received = work.entity(product.ref)
        TavernTriples.gained(machine, product.ref)
        return received
    }

    fun retainAuras(machine: ResolutionMachine, product: SimEntityRef, gained: SimEntityRef) {
        val work = machine.work
        val retained = work.auraContributions.filter { contribution ->
            contribution.target == product && work.entity(contribution.source).abilities.any {
                it.id == contribution.abilityId && it.definition.aura?.retainTavernStats == true
            }
        }
        if (retained.isEmpty()) return
        if (product == gained) work.auraContributions = work.auraContributions - retained.toSet()
        val executor = EffectExecutor(machine)
        for (contribution in retained) {
            if (product == gained) for ((tag, amount) in contribution.modifiers) {
                work.set(gained, tag, Math.subtractExact(machine.number(gained, tag), amount))
            }
            executor.enchant(gained, EnchantmentDefinition("retained-shop-aura", contribution.modifiers), contribution.source)
        }
    }

    private fun upgradeId(level: Int) = "TB_BaconShopTechUp${level.toString().padStart(2, '0')}_Button"

    fun goods(state: SimulationState, recruit: RecruitState) = state.entities.values.filter {
        it.controllerId == recruit.shopkeeperId && it.zone == "PLAY" && it.tags["CARDTYPE"] in goodsTypes
    }.sortedBy { it.position }

    private fun healthPurchase(product: SimEntity, button: SimEntity, rules: RuleSet): Boolean {
        val tag = "BACON_COSTS_HEALTH_TO_BUY"
        val productFlag = product.tags[tag] ?: product.tags["2911"] ?: rules.find(product.cardId)?.baseTags?.get(tag)
        return productFlag == "1" || (button.tags[tag] ?: button.tags["2911"]) == "1"
    }

    private fun hero(state: SimulationState, playerId: Int) = state.entities.values.singleOrNull {
        it.controllerId == playerId && it.zone == "PLAY" && it.tags["CARDTYPE"] == "HERO"
    } ?: throw RequiredInformation("tavern:hero:$playerId", "生命值购买需要己方英雄")

    private fun canPayHealth(state: SimulationState, playerId: Int, button: SimEntity): Boolean {
        val cost = button.number("COST") ?: return false
        val hero = hero(state, playerId)
        if (cost < 0) return false
        if (cost == 0 || (hero.number("IMMUNE") ?: 0) > 0 || (hero.number("DIVINE_SHIELD") ?: 0) > 0) return true
        fun amount(tag: String) = hero.number(tag)
            ?: throw RequiredInformation(ResolutionQuery.attributeKey(hero.ref, tag), "生命值购买需要英雄的 $tag")
        return amount("HEALTH").toLong() - amount("DAMAGE") + amount("ARMOR") > cost
    }

    fun gainGold(machine: ResolutionMachine, player: SimEntity, amount: Int, afterRecruits: Int = 0) {
        if (afterRecruits > 0) {
            if (amount == 0) return
            val recruit = requireNotNull(machine.work.recruit)
            val total = Math.addExact(recruit.pendingGold.getOrDefault(afterRecruits, 0), amount)
            machine.work.recruit = recruit.copy(pendingGold = recruit.pendingGold + (afterRecruits to total))
            return
        }
        val limit = machine.number(player.ref, "MAXRESOURCES")
        val gain = minOf(amount.toLong(), (limit - gold(player)).coerceAtLeast(0L)).toInt()
        val used = player.number("RESOURCES_USED") ?: 0
        val refund = minOf(used, gain)
        machine.work.set(player.ref, "RESOURCES_USED", used - refund)
        machine.work.set(player.ref, "TEMP_RESOURCES", Math.addExact(player.number("TEMP_RESOURCES") ?: 0, gain - refund))
    }

    fun gold(player: SimEntity): Long =
        (player.number("RESOURCES") ?: 0).toLong() + (player.number("TEMP_RESOURCES") ?: 0) - (player.number("RESOURCES_USED") ?: 0)

    fun payScheduledGold(machine: ResolutionMachine, player: SimEntity) {
        val recruit = requireNotNull(machine.work.recruit)
        if (recruit.pendingGold.isEmpty()) return
        recruit.pendingGold[1]?.let { gainGold(machine, player, it) }
        val playerEntityId = recruit.actionId(player.ref)
        for (tracker in machine.work.zone(recruit.playerId, "PLAY").filter {
            it.cardId == nextRecruitGoldTracker && it.tags["CARDTYPE"] == "ENCHANTMENT" && it.number("ATTACHED") == playerEntityId
        }) {
            machine.work.replace(tracker.copy(tags = tracker.tags + mapOf("ZONE" to "GRAVEYARD", "ATTACHED" to "0")))
        }
        val remaining = recruit.pendingGold.filterKeys { it > 1 }.mapKeys { it.key - 1 }
        machine.work.recruit = recruit.copy(pendingGold = remaining)
    }

    private fun SimEntity.affordable(gold: Long) = number("COST")?.let { it >= 0 && it <= gold } == true

    private fun spend(machine: ResolutionMachine, player: SimEntity, button: SimEntity) =
        spend(machine, player, machine.number(button.ref, "COST"))

    fun spend(machine: ResolutionMachine, player: SimEntity, cost: Int) {
        if (cost < 0 || cost > gold(player)) throw UnsupportedMechanic("可用金币不足或按钮费用无效")
        for (tag in listOf("RESOURCES", "TEMP_RESOURCES", "RESOURCES_USED"))
            if (player.number(tag) == null) machine.work.set(player.ref, tag, 0)
        EffectExecutor(machine).spendMana(requireNotNull(player.number("PLAYER_ID")), cost)
        machine.work.set(player.ref, "NUM_RESOURCES_SPENT_THIS_GAME", Math.addExact(player.number("NUM_RESOURCES_SPENT_THIS_GAME") ?: 0, cost))
        TavernTrade.spendForTimewarp(machine, player, cost)
        if (cost > 0) machine.emit(EventKindEnum.TAVERN_GOLD_SPENT, player.ref, null, cost)
    }
}
