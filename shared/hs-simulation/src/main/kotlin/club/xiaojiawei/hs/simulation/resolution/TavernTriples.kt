package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.FlagStateEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆随从三连合成与首次打出奖励
 * @author 肖嘉威
 * @date 2026/11/21 15:03
 */
internal object TavernTriples {
    private val baseKeywords = setOf("TAUNT", "DIVINE_SHIELD", "WINDFURY", "MEGA_WINDFURY", "STEALTH",
        "REBORN", "VENOMOUS", "POISONOUS", "ELUSIVE", "IMMUNE", "CLEAVE", "DEATHRATTLE", "KEYWORD_RESILIENT")

    private data class Triple(val normalId: String, val copies: List<SimEntity>)

    private fun doubles(machine: ResolutionMachine, recruit: RecruitState): Boolean =
        machine.work.zone(recruit.playerId, "PLAY").any { it.tags["CARDTYPE"] == "HERO_POWER" &&
            it.number("SILENCED") != 1 && machine.rules.find(it.cardId)?.baseTags?.get("BACON_DOUBLES") == "1" }

    private fun ingredients(machine: ResolutionMachine, gained: SimEntity?, recruit: RecruitState, count: Int): Triple? {
        val owned = machine.work.entities.values.filter {
            it.controllerId == recruit.playerId && it.zone in setOf("PLAY", "HAND") && it.tags["CARDTYPE"] == "MINION" &&
                it.number("BACON_TIMEWARP_LOCKED") != 1
        }
        fun wild(card: SimEntity) = card.number("SILENCED") != 1 &&
            (card.number("3062") ?: machine.rules.find(card.cardId)?.baseTags?.get("3062")?.toInt()) == 18
        fun premium(card: SimEntity) = card.number("PREMIUM") == 1 || (card.number("BACON_TRIPLED_BASE_MINION_ID") ?: 0) > 0 ||
            machine.rules.find(card.cardId)?.baseTags?.containsKey("BACON_TRIPLED_BASE_MINION_ID") == true
        if (gained != null && owned.none(::wild)) {
            if (premium(gained)) return null
            val copies = owned.filter { it.cardId == gained.cardId }
            if (copies.size < count) return null
            if (copies.size == count) return Triple(requireNotNull(gained.cardId), copies)
        }
        val source = gained?.ref ?: machine.work.freeze().player(recruit.playerId)?.ref ?: return null
        val context = AbilityContext(machine.work.freeze(), source, recruit.playerId)
        val query = machine.query(context)
        val candidates = mutableListOf<Triple>()
        fun consider(copies: List<SimEntity>) {
            if (gained != null && gained !in copies) return
            val identities = copies.filterNot(::wild)
            val base = identities.firstOrNull() ?: copies.firstOrNull { !premium(it) } ?: return
            val id = base.cardId ?: return
            if (identities.any { it.cardId != id || premium(it) }) return
            if (identities.isNotEmpty() && identities.size != count && identities.any {
                    !query.matches(RuleCondition.HasRace(EntitySelector.Ref(it.ref), CardRaceEnum.ELEMENTAL))
                }) return
            candidates += Triple(id, copies)
        }
        for (i in owned.indices) for (j in 0 until i) {
            if (count == 2) consider(listOf(owned[i], owned[j]))
            else for (k in 0 until j) consider(listOf(owned[i], owned[j], owned[k]))
        }
        if (candidates.size <= 1) return candidates.singleOrNull()
        fun key(triple: Triple) = triple.copies.map { recruit.actionId(it.ref) }.sorted().joinToString(",")
        val valid = candidates.associateBy(::key)
        val selected = machine.currentEffectInformation("tavern:triple-ingredients:$source:${valid.keys.joinToString("/")}",
            "需要实际合成金色随从的 $count 个实体编号，按编号升序排列。候选为 ${valid.keys.joinToString(" / ")}")
        return valid[selected] ?: throw UnsupportedMechanic("三连材料与当前可用组合不符")
    }

    fun gained(machine: ResolutionMachine, ref: SimEntityRef) {
        val work = machine.work
        val recruit = work.recruit ?: return
        val card = work.entity(ref)
        if (card.controllerId != recruit.playerId || card.tags["CARDTYPE"] != "MINION" || card.cardId == null ||
            card.number("BACON_TIMEWARP_LOCKED") == 1) return
        val count = if (doubles(machine, recruit)) 2 else 3
        val triple = ingredients(machine, card, recruit, count)
        if (triple == null) {
            if (card.number("BACON_TRIPLE_CANDIDATE") == 1)
                throw UnsupportedMechanic("当前三连还需要能够替代此随从的实体")
            return
        }
        combine(machine, recruit, triple)
    }

    fun recheck(machine: ResolutionMachine) {
        while (true) {
            val recruit = machine.work.recruit ?: return
            if (!doubles(machine, recruit)) return
            val triple = ingredients(machine, null, recruit, 2) ?: return
            combine(machine, recruit, triple)
        }
    }

    private fun combine(machine: ResolutionMachine, recruit: RecruitState, triple: Triple) {
        val work = machine.work
        val (normalId, copies) = triple
        val ref = copies.first().ref
        val normal = machine.rules[normalId] ?: throw UnsupportedMechanic("缺少三连普通随从规则：$normalId")
        if (normal.baseTags["BACON_TRIPLED_BASE_MINION_ID"] != null) return
        val golden = machine.rules.find(normal.tavernGoldenCardId)
            ?: throw UnsupportedMechanic("缺少普通随从与金色随从的对应规则：$normalId")
        if (copies.filter { it.cardId == normalId }.mapNotNull { it.number("BACON_TRIPLE_UPGRADE_MINION_ID") }
                .any { normal.baseTags["BACON_TRIPLE_UPGRADE_MINION_ID"]?.toInt() != it })
            throw UnsupportedMechanic("客户端三连卡号与规则登记的金色卡号不符")
        if (copies.any { it.number("SILENCED") == 1 } || golden.unsupportedFeatures.isNotEmpty())
            throw UnsupportedMechanic("无法恢复本次三连的随从状态或金色能力：${golden.cardId}")
        val hand = work.zone(recruit.playerId, "HAND")
        val enchantments = copies.flatMap { copy -> copy.enchantments.map { copy to it } }
            .sortedBy { (_, enchantment) -> enchantment.acquiredOrder }
        if (enchantments.any { (_, enchantment) -> enchantment.definition.duration != EffectDurationEnum.PERMANENT ||
                    enchantment.assignedStats.isNotEmpty() })
            throw UnsupportedMechanic("三连包含尚未建模的临时附魔或属性赋值")
        val keywords = baseKeywords + enchantments.flatMap { (_, enchantment) -> enchantment.definition.modifiers.keys }
            .filter { it in MagneticPlay.keywords }
        val tracked = setOf("ATK", "HEALTH") + keywords
        for (copy in copies) {
            val enchantmentIds = copy.enchantments.map { it.id }.toSet()
            if (copy.abilities.any { it.origin == AbilityOriginEnum.GRANTED && it.enchantmentId !in enchantmentIds })
                throw UnsupportedMechanic("三连需要授予能力对应的附魔实例")
            val inherited = copy.enchantments.flatMap { it.definition.modifiers.entries }
            if (inherited.any { it.key !in tracked }) throw UnsupportedMechanic("无法继承三连中的特殊附魔")
            val auras = work.auraContributions.filter { it.target == copy.ref }.flatMap { it.modifiers.entries }
            val printed = machine.rules.find(copy.cardId) ?: throw UnsupportedMechanic("缺少三连材料规则：${copy.cardId}")
            for (tag in tracked) {
                val base = printed.baseTags[tag]?.toInt() ?: 0
                val expected = (inherited + auras).filter { it.key == tag }.sumOf { it.value.toLong() } + base
                val actual = copy.tags[tag]?.toLong() ?: if (tag in keywords) 0L else
                    throw RequiredInformation(ResolutionQuery.attributeKey(copy.ref, tag), "合成金色随从需要材料当前的攻血")
                if (actual != expected) throw UnsupportedMechanic("无法确认三连属性的附魔来源：${copy.ref}/$tag")
            }
        }
        val hero = work.zone(recruit.playerId, "PLAY").singleOrNull { it.tags["CARDTYPE"] == "HERO" }
            ?: throw UnsupportedMechanic("三连计数需要己方英雄")
        for (copy in copies) work.replace(copy.copy(tags = copy.tags + mapOf("ZONE" to "SETASIDE", "ZONE_POSITION" to "0")))
        work.compact(recruit.playerId, "HAND")
        work.compact(recruit.playerId, "PLAY")
        val result = work.newReference()
        val spellTier = if (TavernSpellcraft.spell(golden)?.copyTier == true) {
            val initial = golden.baseTags["TAG_SCRIPT_DATA_NUM_1"]?.toIntOrNull()
                ?: throw UnsupportedMechanic("金色塑造法术来源缺少初始等级")
            if (copies.filter { it.cardId == normalId }.all { TavernSpellcraft.tier(machine, it.ref) == initial }) emptyMap() else {
                val player = requireNotNull(work.freeze().player(recruit.playerId))
                val maximum = machine.number(player.ref, "BACON_MAX_PLAYER_TECH_LEVEL")
                val observed = machine.currentEffectInformation("tavern:triple-spellcraft-tier:$ref",
                    "需要三连后金色来源的实际塑造法术奖励等级").toIntOrNull()
                if (observed == null || observed !in 1..maximum) throw UnsupportedMechanic("三连后的奖励等级不在本局酒馆等级范围内")
                mapOf("TAG_SCRIPT_DATA_NUM_1" to observed.toString())
            }
        } else emptyMap()
        val substitutes = copies.filter { it.cardId != normalId }
        val inheritedKeywords = buildMap {
            for ((_, enchantment) in enchantments) {
                for (tag in enchantment.definition.modifiers.keys) if (tag in keywords) put(tag, "0")
            }
            if (substitutes.isNotEmpty()) put("DIVINE_SHIELD", "0")
        }
        val tags = EffectExecutor.generatedDefaults + inheritedKeywords + golden.baseTags + spellTier + mapOf(
            "ZONE" to "HAND", "ZONE_POSITION" to (hand.count { it !in copies } + 1).toString(),
            "CONTROLLER" to recruit.playerId.toString(), "PREMIUM" to "1", "NUM_TURNS_IN_HAND" to "1")
        work.replace(SimEntity(result, golden.cardId, tags, work.instantiate(result, golden.abilities), races = golden.baseRaces))
        val executor = EffectExecutor(machine)
        for (substitute in substitutes) {
            val printed = requireNotNull(machine.rules.find(substitute.cardId)).baseTags
            val modifiers = mapOf("ATK" to printed.getValue("ATK").toInt(), "HEALTH" to printed.getValue("HEALTH").toInt(),
                "DIVINE_SHIELD" to 1)
            executor.enchant(result, EnchantmentDefinition("BG26_175e", modifiers), substitute.ref)
        }
        for ((copy, enchantment) in enchantments) {
            val granted = copy.abilities.filter { it.enchantmentId == enchantment.id }
            if (granted.map { it.definition.id } != enchantment.definition.abilities.map { it.id })
                throw UnsupportedMechanic("三连需要完整的附魔能力实例")
            val source = if (enchantment.source == copy.ref) result else enchantment.source
            executor.enchant(result, enchantment.definition, source, granted)
        }
        work.set(hero.ref, "PLAYER_TRIPLES", Math.incrementExact(hero.number("PLAYER_TRIPLES") ?: 0))
        val pool = recruit.pool?.let {
            val reservations = it.reservations.toMutableMap()
            val held = copies.flatMap { copy -> reservations.remove(copy.ref).orEmpty() }
            if (held.isNotEmpty()) reservations[result] = held
            it.withInventory(it.available, reservations)
        }
        val rewards = recruit.tripleRewards - copies.map { it.ref }.toSet()
        work.recruit = recruit.copy(pool = pool, tripleRewards = rewards + (result to FlagStateEnum.TRUE))
        if (golden.baseTags["3062"] == "18") gained(machine, result)
    }

    const val generatedReward = "TAVERN_GENERATED_TRIPLE_REWARD"

    fun markGeneratedReward(work: ResolutionState, ref: SimEntityRef) {
        work.set(ref, generatedReward, 1)
        work.recruit?.let { work.recruit = it.copy(tripleRewards = it.tripleRewards + (ref to FlagStateEnum.TRUE)) }
    }

    fun reward(machine: ResolutionMachine, source: SimEntityRef) {
        val work = machine.work
        val recruit = work.recruit ?: return
        val eligibility = recruit.tripleRewards[source] ?: return
        val remaining = recruit.tripleRewards - source
        val eligible = when (eligibility) {
            FlagStateEnum.TRUE -> true
            FlagStateEnum.FALSE -> false
            FlagStateEnum.UNKNOWN -> when (machine.informationValue("tavern:triple-reward:$source",
                "需要确认该金色随从仍可领取三连奖励：1 表示可领取，0 表示已领取或无奖励")) {
                "1" -> true
                "0" -> false
                else -> throw UnsupportedMechanic("三连奖励领取资格必须为 0 或 1")
            }
        }
        if (eligible) {
            if (doubles(machine, recruit)) {
                val context = AbilityContext(work.freeze(), source, recruit.playerId)
                machine.pushProgram(EffectProgram(listOf(Effect.AddToHand("BG28_810"))), context)
            } else grantReward(machine, source, recruit.playerId)
        }
        work.recruit = requireNotNull(work.recruit).copy(tripleRewards = remaining)
    }

    fun grantReward(machine: ResolutionMachine, source: SimEntityRef, playerId: Int) {
        val work = machine.work
        val player = requireNotNull(work.freeze().player(playerId))
        val handSize = work.zone(playerId, "HAND").size
        if (handSize >= machine.number(player.ref, "MAXHANDSIZE")) return
        val maximum = machine.number(player.ref, "BACON_MAX_PLAYER_TECH_LEVEL")
        val next = minOf(Math.incrementExact(machine.number(player.ref, "PLAYER_TECH_LEVEL")), maximum)
        val tier = if (next <= 6) next else machine.informationValue("tavern:triple-reward-tier:$source",
            "需要当前玩法的三连奖励等级").toIntOrNull()?.takeIf { it in 1..maximum }
            ?: throw UnsupportedMechanic("三连奖励等级不在当前对局等级范围内")
        val reward = machine.rules["TB_BaconShop_Triples_01"] ?: throw UnsupportedMechanic("缺少三连奖励规则")
        val ref = work.newReference()
        val tags = EffectExecutor.generatedDefaults + reward.baseTags + mapOf(
            "ZONE" to "HAND", "ZONE_POSITION" to (handSize + 1).toString(),
            "CONTROLLER" to playerId.toString(), "NUM_TURNS_IN_HAND" to "1",
            "COST" to "0", "TAG_SCRIPT_DATA_NUM_1" to tier.toString())
        work.replace(SimEntity(ref, reward.cardId, tags, work.instantiate(ref, reward.abilities)))
    }
}
