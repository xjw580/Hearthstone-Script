package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆战队的随从类型选择与属性奖励结算
 * @author 肖嘉威
 * @date 2026/12/2 17:57
 */
internal class TavernWarband(private val machine: ResolutionMachine, private val context: AbilityContext) {
    private val work get() = machine.work
    private val query = machine.query(context)
    private val executor = EffectExecutor(machine)
    private val friendly get() = query.select(EntitySelector.Minions(SideEnum.FRIENDLY))

    fun resolve(effect: TavernWarbandEffect) {
        when (effect) {
            is TavernWarbandEffect.BuffEachType -> {
                val (attack, health) = if (effect.growsWithTurnSpells) {
                    val id = requireNotNull(work.entity(context.source).cardId)
                    TavernSpellGrowth.stats(machine, context, id, thisTurn = true)
                } else rewardStats()
                val reward = EnchantmentDefinition(
                    "menagerie-stats",
                    mapOf("ATK" to attack, "HEALTH" to health),
                    duration = effect.duration
                )
                oneOfEachType().forEach { executor.enchant(it, reward, context.source) }
            }

            TavernWarbandEffect.GainStatsAndKeywordPerType -> {
                val (attack, health) = rewardStats()
                val reward = EnchantmentDefinition("menagerie-stats", mapOf("ATK" to attack, "HEALTH" to health))
                repeat(oneOfEachType(randomize = false).size) {
                    executor.enchant(context.source, reward, context.source)
                    executor.execute(Effect.GainTavernBonusKeywords(1), context)
                }
            }

            TavernWarbandEffect.StripAttackTargetKeywords -> context.event?.target?.let(executor::stripTavernBonusKeywords)
            TavernWarbandEffect.ImproveSummonAttack -> {
                val source = work.entity(context.source)
                val gain = machine.informationValue(
                    "tavern:summon-attack-step:${source.cardId}",
                    "需要此形态每召唤一个野兽时卡面攻击力奖励的增长量"
                )
                    .toIntOrNull()?.takeIf { it > 0 } ?: throw UnsupportedMechanic("攻击力奖励的增长量必须为正整数")
                val modifiers = buildMap {
                    put("TAG_SCRIPT_DATA_NUM_2", gain)
                    if ("3" in source.tags) put("3", gain)
                }
                executor.enchant(
                    source.ref,
                    EnchantmentDefinition(
                        "summon-attack-reward",
                        modifiers,
                        duration = EffectDurationEnum.THROUGH_TAVERN_COMBAT
                    ),
                    source.ref
                )
            }

            is TavernWarbandEffect.SacrificeForDeathrattle -> {
                val target = query.select(EntitySelector.Chosen("target")).singleOrNull() ?: return
                val minion = executor.copyCurrentCard(work.entity(target), context.controllerId)
                val summon = TavernWarbandEffect.SummonSacrificed(minion, effect.count)
                val ability = AbilityDefinition(
                    "summon-sacrificed",
                    AbilityKindEnum.DEATHRATTLE,
                    program = EffectProgram(listOf(summon))
                )
                executor.execute(Effect.Destroy(EntitySelector.Ref(target)), context)
                executor.enchant(
                    context.source, EnchantmentDefinition(
                        "sacrificed-minion", mapOf("DEATHRATTLE" to 1),
                        listOf(ability), EffectDurationEnum.UNTIL_NEXT_RECRUIT
                    ), context.source
                )
            }

            is TavernWarbandEffect.SummonSacrificed -> {
                val owner = context.controllerId
                repeat(effect.count) {
                    if (executor.hasSummonSpace(
                            owner,
                            work.freeze().boardSize(owner),
                            effect.minion.cardId,
                            effect.minion.races
                        )
                    ) {
                        val copy = executor.copyCurrentCard(effect.minion, owner, removeExternalAuras = false)
                        val position = machine.query(context).value(IntValue.DeathrattleSummonPosition)
                        work.replace(copy)
                        executor.place(copy, owner, position, emitSummon = true)
                    }
                }
            }

            is TavernWarbandEffect.GainPlainCopies -> {
                val pool = friendly.mapNotNull { ref ->
                    val entity = work.entity(ref)
                    val definition = machine.rules.find(entity.cardId) ?: throw RequiredInformation(
                        "card:$ref",
                        "镜像复制需要候选随从的定义"
                    )
                    when {
                        definition.baseTags["4503"] == "1" -> null
                        definition.baseTags["PREMIUM"] == "1" -> definition.baseTags["TAVERN_BASE_CARD_ID"]
                        else -> definition.cardId
                    }
                }
                if (pool.isEmpty()) return
                val cardId =
                    pool[if (pool.size == 1) 0 else machine.randomOutcome(List(pool.size) { 1.0 }, "随机友方随从")]
                executor.execute(Effect.AddToHand(cardId, effect.count), context)
            }

            is TavernWarbandEffect.MultiplyLowestAttackStats -> {
                val targets = mutableListOf<SimEntityRef>()
                val byAttack = friendly.groupBy { machine.number(it, "ATK") }.toSortedMap()
                for (group in byAttack.values) {
                    val left = 2 - targets.size
                    targets += if (group.size <= left) group else machine.selectRandom(group, left, true)
                    if (targets.size == 2) break
                }
                for (ref in targets) {
                    val atk = machine.number(ref, "ATK")
                    val health = machine.number(ref, "HEALTH") - machine.number(ref, "DAMAGE")
                    executor.enchant(
                        ref, EnchantmentDefinition(
                            "scale-minion-stats", mapOf(
                                "ATK" to Math.multiplyExact(effect.factor - 1, atk),
                                "HEALTH" to Math.multiplyExact(effect.factor - 1, health)
                            )
                        ), context.source
                    )
                }
            }

            TavernWarbandEffect.RepeatSpellOnLeft -> {
                val event = context.event ?: return
                val spell = event.source?.let(work::entity) ?: return
                val target = event.spellTarget ?: return
                if (work.entities[target]?.controllerId != context.controllerId || target !in friendly) return
                val left = EntitySelector.RelativePositions(EntitySelector.Ref(target), -1..-1)
                val cardId = spell.cardId ?: throw RequiredInformation("card:${spell.ref}", "重复施放需要原始法术卡号")
                executor.execute(Effect.CastTavernSpell(cardId, left), context)
            }
        }
    }

    private fun rewardStats() =
        query.number(context.source, "TAG_SCRIPT_DATA_NUM_1") to query.number(context.source, "TAG_SCRIPT_DATA_NUM_2")

    private fun oneOfEachType(randomize: Boolean = true): List<SimEntityRef> {
        val races = friendly.associateWith(query::tavernMinionRaces).filterValues { it.isNotEmpty() }
        val selected = mutableListOf<SimEntityRef>()
        val assignments = mutableMapOf<CardRaceEnum, SimEntityRef>()
        fun assign(ref: SimEntityRef, visited: MutableSet<CardRaceEnum>): Boolean {
            for (race in races.getValue(ref)) {
                if (!visited.add(race)) continue
                val occupied = assignments[race]
                if (occupied == null || assign(occupied, visited)) {
                    assignments[race] = ref
                    return true
                }
            }
            return false
        }
        // 每个随从最多吃一次增益。双种族可让出已占用的种族，全种族可代表空余类型。
        val specific = races.filterValues { CardRaceEnum.ALL !in it }.keys.toList()
        val ordered = if (!randomize || specific.size < 2 || specific.flatMap { races.getValue(it) }.distinct().size ==
            specific.sumOf { races.getValue(it).size }
        ) specific else machine.selectRandom(specific, specific.size, true)
        for (ref in ordered) if (assign(ref, mutableSetOf())) selected += ref
        selected += races.filterValues { CardRaceEnum.ALL in it }.keys
        return selected
    }
}
