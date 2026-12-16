package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.CardRuleDefinition
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.TargetSpec
import club.xiaojiawei.hs.sdk.cards.RecruitState
import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimEntityRef
import club.xiaojiawei.hs.sdk.cards.TavernPool

/**
 * 酒馆共享池的副本归还及按席位抽取
 * @author 肖嘉威
 * @date 2026/11/21 14:45
 */
internal object TavernPoolDraw {
    fun randomReward(machine: ResolutionMachine, context: AbilityContext, effect: Effect.GainRandomTavernCard,
                     allowedRaces: Set<CardRaceEnum> = emptySet(), rewardIndex: Int? = null): TavernPoolReward? {
        val recruit = machine.work.recruit
        if (!machine.work.isTavernPlayer(context.controllerId)) throw UnsupportedMechanic("随机酒馆奖励需要酒馆玩家")
        val tier = machine.query(context).value(effect.tier ?: IntValue.CurrentTavernTier)
        if (tier < 1) throw UnsupportedMechanic("随机奖励需要正数酒馆等级")
        val source = machine.work.entity(context.source).cardId
        fun eligible(id: String, printed: Int): Boolean {
            if (printed !in 1..tier || (effect.tier != null || effect.currentTierOnly) && printed != tier) return false
            val rule = machine.rules[id] ?: throw UnsupportedMechanic("随机奖励缺少定义：$id")
            return rule.baseTags["CARDTYPE"] == effect.cardType.name && id != source &&
                    (allowedRaces.isEmpty() || allowedRaces.any { ResolutionQuery.includesRace(rule.baseRaces.orEmpty(), it) }) &&
                    (effect.printedCost == null || rule.baseTags["COST"]?.toIntOrNull() == effect.printedCost) &&
                    (source == null || rule.tavernGoldenCardId != source) &&
                    (effect.requiredKeyword == null || (rule.baseTags[effect.requiredKeyword]?.toIntOrNull() ?: 0) > 0) &&
                    effect.race?.let { ResolutionQuery.includesRace(rule.baseRaces.orEmpty(), it) } != false
        }
        fun observedReward() = machine.currentEffectInformation(
            "tavern:random-card:${context.source}" + rewardIndex?.let { ":$it" }.orEmpty(), "提供本次实际获得的酒馆卡号，无奖励时提供空字符串"
        ).trim()
        val pool = if (recruit == null && effect.cardType == CardTypeEnum.BATTLEGROUND_SPELL)
            context.state.tavernCombatOrigins?.pool(context.controllerId)
        else recruit?.pool
        if (pool == null) {
            val id = observedReward()
            if (id.isEmpty()) return null
            val printed = machine.rules[id]?.baseTags?.get("TECH_LEVEL")?.toIntOrNull()
                ?: throw UnsupportedMechanic("随机奖励缺少酒馆等级：$id")
            if (!eligible(id, printed) || effect.grantsMinionStats && grantsMinionStats(machine.rules[id]!!) == false)
                throw UnsupportedMechanic("随机奖励不符合卡牌的筛选条件：$id")
            return TavernPoolReward(id, printed)
        }
        val candidates = pool.cards.keys.sorted().filter { pool.available.getValue(it) > 0 && eligible(it, pool.cards.getValue(it).tier) }
        val ready = if (effect.grantsMinionStats) {
            val qualifications = candidates.associateWith { id ->
                pool.cards.getValue(id).grantsMinionStats ?: grantsMinionStats(machine.rules[id]!!)
            }
            if (null in qualifications.values) {
                val actual = observedReward()
                if (actual.isEmpty() && true !in qualifications.values) return null
                if (actual !in qualifications || qualifications[actual] == false)
                    throw UnsupportedMechanic("实际奖励不属于可用的随从属性增益法术：$actual")
                return TavernPoolReward(actual, pool.cards.getValue(actual).tier)
            }
            candidates.filter { qualifications[it] == true }
        } else candidates
        if (ready.isEmpty()) return null
        val id = weightedCard(machine, pool, pool.available, ready, "随机获得酒馆卡牌")
        return TavernPoolReward(id, pool.cards.getValue(id).tier)
    }

    private fun grantsMinionStats(rule: CardRuleDefinition): Boolean? {
        rule.baseTags["4254"]?.toIntOrNull()?.let { return it > 0 }
        if (rule.unsupportedFeatures.isNotEmpty()) return null
        val play = rule.abilities.singleOrNull { it.kind == AbilityKindEnum.PLAY } ?: return null
        if (play.program.effects.isEmpty()) return null
        val grants = play.program.effects.map { effect ->
            when (effect) {
                is Effect.ModifyStats, is Effect.IncreaseTavernMinionStats -> {
                    val modifiers = if (effect is Effect.ModifyStats) listOfNotNull(effect.attack, effect.health)
                        else (effect as Effect.IncreaseTavernMinionStats).let { listOf(it.attack, it.health) }
                    val amounts = modifiers.map { value ->
                        when (value) {
                            is IntValue.Constant -> value.value > 0
                            is IntValue.Tag -> if (value.target == EntitySelector.Self)
                                rule.baseTags[value.name]?.toIntOrNull()?.let { it > 0 } else null
                            IntValue.CurrentTavernTier -> true
                            else -> null
                        }
                    }
                    when {
                        true in amounts && (effect is Effect.IncreaseTavernMinionStats ||
                                effect is Effect.ModifyStats && targetsMinions(effect.targets, play.targets)) -> true
                        amounts.all { it == false } -> false
                        else -> null
                    }
                }
                is Effect.Enchant -> {
                    val modifiers = effect.enchantment.modifiers
                    val positive = (modifiers["ATK"] ?: 0) > 0 || (modifiers["HEALTH"] ?: 0) > 0
                    when {
                        positive && targetsMinions(effect.targets, play.targets) -> true
                        !positive && effect.enchantment.abilities.isEmpty() -> false
                        else -> null
                    }
                }
                is Effect.GainGold, is Effect.AddToHand, is Effect.DiscoverTavernMinion,
                is Effect.DiscoverTavernSpell, is Effect.GainRandomTavernCard -> false
                else -> null
            }
        }
        return when {
            true in grants -> true
            rule.abilities.size == 1 && grants.all { it == false } -> false
            else -> null
        }
    }

    private fun targetsMinions(selector: EntitySelector, targets: List<TargetSpec>): Boolean = when (selector) {
        is EntitySelector.Minions, EntitySelector.TavernMinions -> true
        is EntitySelector.Filtered -> targetsMinions(selector.candidates, targets)
        is EntitySelector.Chosen -> targets.singleOrNull { it.key == selector.key }
            ?.let { targetsMinions(it.candidates, emptyList()) } == true
        else -> false
    }

    fun matchesType(rule: CardRuleDefinition, races: Set<CardRaceEnum>): Boolean {
        if (rule.baseTags["CARDTYPE"] != "MINION") return false
        val tribes = rule.baseRaces ?: throw UnsupportedMechanic("新增商品缺少印刷种族：${rule.cardId}")
        if (races.isEmpty()) return true
        if (CardRaceEnum.ALL in races) return tribes.isNotEmpty()
        return tribes.any { it in races } || CardRaceEnum.ALL in tribes
    }

    fun matchingPoolOffer(machine: ResolutionMachine, key: String, pool: TavernPool, tier: Int,
                                  races: Set<CardRaceEnum>?, minimumTier: Int = 1): TavernOffer? {
        val ids = pool.cards.keys.sorted().filter { id ->
            if (pool.available.getValue(id) == 0 || pool.cards.getValue(id).tier !in minimumTier..tier) return@filter false
            val rule = machine.rules[id] ?: throw UnsupportedMechanic("新增商品缺少卡牌定义：$id")
            matchesType(rule, races.orEmpty())
        }
        if (ids.isEmpty()) return null
        val id = when {
            races != null && (races.size != 1 || CardRaceEnum.ALL in races) -> {
                val fields = machine.offerFields(key, "需要多类型或无类型目标在本次结算中实际新增的 cardId；未上架时留空")
                val actual = fields["cardId"] ?: throw UnsupportedMechanic("缺少本次新增商品的 cardId")
                if (actual.isEmpty()) return null
                if (actual !in ids) throw UnsupportedMechanic("实际商品不符合当前卡池或随从类型：$actual")
                actual
            }
            else -> weightedCard(machine, pool, pool.available, ids, "新增酒馆随从")
        }
        val item = pool.cards.getValue(id)
        return TavernOffer(id, item.cost, item.tags)
    }

    private fun weightedCard(machine: ResolutionMachine, pool: TavernPool, available: Map<String, Int>,
                             ids: List<String>, description: String): String {
        if (ids.size == 1) return ids.single()
        val weights = ids.map { available.getValue(it).toDouble() * pool.cards.getValue(it).weight }
        return ids[machine.randomOutcome(weights, "$description：${ids.joinToString()}")]
    }

    fun replaceOffers(pool: TavernPool, replacements: Map<SimEntityRef, String>): TavernPool {
        if (replacements.isEmpty()) return pool
        val released = pool.release(replacements.keys)
        val available = released.available.toMutableMap()
        val reservations = released.reservations.toMutableMap()
        for ((ref, id) in replacements) {
            val count = available.getValue(id)
            if (count == 0) throw UnsupportedMechanic("变形结果超过实际共享池库存：$id")
            available[id] = count - 1
            reservations[ref] = listOf(id)
        }
        return released.withInventory(available, reservations)
    }

    fun reserveCopy(machine: ResolutionMachine, pool: TavernPool, product: SimEntity, ref: SimEntityRef): TavernPool {
        val id = requireNotNull(product.cardId)
        val held = pool.reservations[product.ref].orEmpty()
        val golden = (product.number("PREMIUM") ?: 0) > 0 || (product.number("BACON_TRIPLED_BASE_MINION_ID") ?: 0) > 0
        val copies = if (!golden && held.all { it == id } && held.size <= 1) {
            if (id in pool.cards) listOf(id) else emptyList()
        } else {
            val base = if (golden) pool.cards.keys.filter { machine.rules[it]?.tavernGoldenCardId == id } else listOf(id)
            val eligible = (held + base).filter { it in pool.cards }.toSet()
            if (eligible.isEmpty()) return pool
            val answer = machine.currentEffectInformation("tavern:copy-pool:${product.ref}",
                "需要这张复制实际占用的普通卡号，以逗号分隔；没有占用时提供空字符串")
            if (answer.isBlank()) emptyList() else answer.split(',').map(String::trim).also { ids ->
                if (ids.any { it !in eligible }) throw UnsupportedMechanic("复制占用包含商品以外的卡号")
            }
        }
        if (copies.isEmpty()) return pool
        val available = pool.available.toMutableMap()
        for (cardId in copies) available[cardId] = (available.getValue(cardId) - 1).coerceAtLeast(0)
        return pool.withInventory(available, pool.reservations + (ref to copies))
    }

    fun draw(machine: ResolutionMachine, recruit: RecruitState, oldStock: List<SimEntityRef>,
             effect: Effect.RefreshTavern? = null, retained: List<SimEntity> = emptyList(), fodder: Int = 0): TavernStock? {
        val original = recruit.pool ?: return null
        val buyer = machine.work.freeze().player(recruit.playerId) ?: return null
        val tier = buyer.number("PLAYER_TECH_LEVEL") ?: return null
        val slots = original.slotsByTier[tier]?.toMutableList() ?: return null
        val pool = original.release(oldStock)
        val available = pool.available.toMutableMap()
        val byType = mutableMapOf<CardTypeEnum, MutableList<String>>()
        for ((id, card) in pool.cards.toSortedMap()) {
            if (card.tier > tier || available.getValue(id) == 0) continue
            val definition = machine.rules[id] ?: return null
            val type = CardTypeEnum.fromTag(definition.baseTags["CARDTYPE"])
            if (type != CardTypeEnum.MINION && type != CardTypeEnum.BATTLEGROUND_SPELL) return null
            byType.getOrPut(type) { mutableListOf() } += id
        }
        fun stock(type: CardTypeEnum) = byType[type].orEmpty().sumOf { available.getValue(it).toLong() }
        val spellType = CardTypeEnum.BATTLEGROUND_SPELL
        val retainedSpells = retained.count { CardTypeEnum.fromTag(it.tags["CARDTYPE"]) == spellType }
        val additional = AuraResolver.tavernBonus(machine.work, buyer.ref, "TAVERN_ADDITIONAL_SPELL_SLOTS")
        val baseSpells = slots.count { it == spellType }
        val availableSpells = (stock(spellType) + retainedSpells - baseSpells).coerceAtLeast(0)
        repeat(minOf(additional.toLong(), (7 - baseSpells).coerceAtLeast(0).toLong(), availableSpells).toInt()) {
            if (slots.size == 7) slots.removeAt(slots.lastIndexOf(CardTypeEnum.MINION))
            slots += spellType
        }
        val regularSlots = slots.toMutableList()
        for (product in retained) regularSlots.remove(CardTypeEnum.fromTag(product.tags["CARDTYPE"]))
        val vacancies = (slots.size - retained.size).coerceAtLeast(0)
        while (regularSlots.size > vacancies) regularSlots.removeLast()
        val extraSpells = if (effect == null) 0 else {
            if (slots.size > 7) return null
            val normalSpells = slots.count { it == spellType }
            val stockLimit = if (effect.bountyCost == null) (stock(spellType) - normalSpells).coerceAtLeast(0) else 7L
            val room = 7 - retained.size - regularSlots.count { it != CardTypeEnum.MINION }
            val extra = minOf(effect.extraSpells.toLong(), room.toLong(), stockLimit).toInt()
            repeat((retained.size + regularSlots.size + extra - 7).coerceAtLeast(0)) {
                regularSlots.removeAt(regularSlots.lastIndexOf(CardTypeEnum.MINION))
            }
            extra
        }
        val minionSlots = regularSlots.indices.filter { regularSlots[it] == CardTypeEnum.MINION }.toMutableList()
        val foodSlots = mutableSetOf<Int>()
        repeat(minOf(fodder, minionSlots.size)) {
            val index = if (minionSlots.size == 1) 0 else machine.randomOutcome(List(minionSlots.size) { 1.0 }, "恶魔饲料的商品位置")
            foodSlots += minionSlots.removeAt(index)
        }
        for ((type, needed) in regularSlots.filterIndexed { index, _ -> index !in foodSlots }.groupingBy { it }.eachCount()) {
            if (stock(type) < needed) return null
        }
        val bountyTier = TavernTrade.bountyTier(machine, recruit.playerId)
        val offers = (regularSlots + List(extraSpells) { spellType }).mapIndexed { index, type ->
            if (index >= regularSlots.size && effect?.bountyCost != null) return@mapIndexed TavernTrade.bounty(machine, effect.bountyCost)
            if (index in foodSlots) return@mapIndexed TavernOffer(TavernDemonFodder.cardId, 3, emptyMap())
            val ids = byType.getValue(type).filter { available.getValue(it) > 0 }
            val id = weightedCard(machine, pool, available, ids, "酒馆商品")
            val card = pool.cards.getValue(id)
            if (type == CardTypeEnum.MINION && card.tier <= bountyTier) return@mapIndexed TavernTrade.bounty(machine)
            available[id] = available.getValue(id) - 1
            val discount = if (index < regularSlots.size) 0 else requireNotNull(effect).discount
            TavernOffer(id, (card.cost - discount).coerceAtLeast(0), card.tags)
        }
        return TavernStock(offers, pool.refreshCost, pool.withInventory(available, pool.reservations))
    }
}

internal data class TavernOffer(val cardId: String, val cost: Int, val tags: Map<String, Int>,
                               val observedTags: Set<String> = emptySet(), val observedCost: Boolean = false,
                               val poolCards: List<String>? = null)
internal data class TavernPoolReward(val cardId: String, val tier: Int)
internal data class TavernStock(val offers: List<TavernOffer>, val nextRefreshCost: Int?, val pool: TavernPool? = null)
