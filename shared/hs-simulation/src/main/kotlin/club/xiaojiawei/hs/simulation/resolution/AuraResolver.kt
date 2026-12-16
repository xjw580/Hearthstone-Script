package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 光环贡献按来源实例记录，仅应用贡献差量，避免重复叠加导入时已有的属性。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal object AuraResolver {
    const val HERO_POWER_DAMAGE_BONUS = "CURRENT_HEROPOWER_DAMAGE_BONUS"
    private val tavernOfferModifiers = setOf("TAVERN_ADDITIONAL_SPELL_SLOTS", "TAVERN_AURA_SPELL_ATTACK", "TAVERN_AURA_SPELL_HEALTH")

    fun tavernBonus(work: ResolutionState, player: SimEntityRef, tag: String): Int =
        contributions(work.freeze(), modifier = tag).filter { it.target == player }.sumOf { it.modifiers.getValue(tag) }

    fun heroPowerDamageBonus(player: SimEntity, contributions: List<AuraContribution>): Int =
        player.number(HERO_POWER_DAMAGE_BONUS) ?: player.number("395")
        ?: contributions.filter { it.target == player.ref }.sumOf { it.modifiers[HERO_POWER_DAMAGE_BONUS] ?: 0 }

    val sourceTrackedKeywords = setOf("TAUNT", "ELUSIVE", "IMMUNE", "CHARGE", "RUSH", "WINDFURY", "POISONOUS",
        "IMMUNE_WHILE_ATTACKING", "CANT_ATTACK", "KEYWORD_RESILIENT")

    fun contributions(state: SimulationState, skipUnsupported: Boolean = false, modifier: String? = null): List<AuraContribution> {
        val result = mutableListOf<AuraContribution>()
        for (source in state.entities.values) {
            val shopSelfAura = state.recruit != null && state.recruit?.shopkeeperId == source.controllerId && source.zone == "PLAY" &&
                    (source.cardId in TavernMechs.automatons || source.cardId in TavernAberrations.dukes || source.cardId == "BG37_007" || source.cardId == "BG37_007_G")
            if (state.recruit != null && source.controllerId != state.recruit?.playerId && !shopSelfAura) continue
            for (ability in source.abilities) {
                if (!ability.enabled || ability.definition.kind != AbilityKindEnum.AURA) continue
                if (modifier != null && ability.definition.aura?.enchantment?.modifiers?.containsKey(modifier) != true) continue
                try {
                    val player = source.number("PLAYER_ID")
                    val zone = source.zone ?: "PLAY".takeIf { player != null } ?: throw RequiredInformation(ResolutionQuery.attributeKey(source.ref, "ZONE"),
                        "光环来源的区域未知：${source.ref}")
                    if (zone !in ability.definition.activeZones) continue
                    val aura = ability.definition.aura ?: throw IllegalArgumentException("光环能力缺少声明：${ability.definition.id}")
                    if (aura.enchantment.abilities.isNotEmpty())
                        throw UnsupportedMechanic("基础光环目前仅支持属性贡献，能力授予光环尚未实现：${ability.definition.id}")
                    val controller = player ?: source.controllerId ?: throw RequiredInformation(ResolutionQuery.attributeKey(source.ref, "CONTROLLER"),
                        "光环来源的控制者未知：${source.ref}")
                    val context = AbilityContext(state, source.ref, if (shopSelfAura) requireNotNull(state.recruit).playerId else controller,
                        abilityInstanceId = ability.id)
                    val query = ResolutionQuery(state, context, emptyMap(), strictMembership =
                        aura.enchantment.modifiers.any { (tag, amount) -> tag in sourceTrackedKeywords && amount != 0 }) { _, _, _ ->
                        throw IllegalArgumentException("持续光环不能随机选择目标")
                    }
                    if (!query.matches(ability.definition.condition)) continue
                    val modifiers = aura.multiplier?.let { expression ->
                        val factor = query.value(expression)
                        aura.enchantment.modifiers.mapValues { (_, amount) -> Math.multiplyExact(amount, factor) }
                    } ?: aura.enchantment.modifiers
                    for (target in query.select(aura.targets)) {
                        val applied = if (skipUnsupported) modifiers.filter { (tag, _) ->
                            val entity = state.entity(target)
                            (entity?.number(tag) != null || entity != null && (tag == HERO_POWER_DAMAGE_BONUS || tag == BattlecryAuras.tag || tag in tavernOfferModifiers)) &&
                                (tag !in sourceTrackedKeywords || tag !in entity.unknownKeywordOrigins)
                        } else modifiers
                        if (applied.isNotEmpty()) result += AuraContribution(ability.id, source.ref, target, applied)
                    }
                } catch (missing: RequiredInformation) {
                    if (!skipUnsupported) throw missing
                } catch (unsupported: UnsupportedMechanic) {
                    if (!skipUnsupported) throw unsupported
                }
            }
        }
        return result
    }

    /** 返回是否改变派生属性；调度器在每轮之后重新检查贡献和死亡。 */
    fun refresh(work: ResolutionState, skipUnsupported: Boolean = false): Boolean {
        val next = contributions(work.freeze(), skipUnsupported)
        for (contribution in work.auraContributions + next) for ((tag, amount) in contribution.modifiers) {
            if (tag !in sourceTrackedKeywords || amount == 0) continue
            val target = work.entities[contribution.target] ?: continue
            if (skipUnsupported && (target.number(tag) == null || tag in target.unknownKeywordOrigins)) continue
            target.number(tag) ?: throw RequiredInformation(ResolutionQuery.attributeKey(target.ref, tag),
                "关键字光环需要当前 $tag")
            if (tag in target.unknownKeywordOrigins)
                throw UnsupportedMechanic("关键字光环目标的来源未知：${contribution.source} -> ${target.ref}/$tag")
        }
        fun totals(values: List<AuraContribution>): Map<Pair<SimEntityRef, String>, Int> {
            val result = linkedMapOf<Pair<SimEntityRef, String>, Int>()
            for (value in values) for ((tag, amount) in value.modifiers) {
                val key = value.target to tag
                if (tag != BattlecryAuras.tag && tag !in tavernOfferModifiers) result[key] = Math.addExact(result[key] ?: 0, amount)
            }
            return result
        }
        val previousTotals = totals(work.auraContributions)
        val nextTotals = totals(next)
        val battlecryChanged = BattlecryAuras.refresh(work, next)
        val changes = linkedMapOf<Pair<SimEntityRef, String>, Int>()
        for (key in previousTotals.keys + nextTotals.keys) {
            val delta = Math.subtractExact(nextTotals[key] ?: 0, previousTotals[key] ?: 0)
            if (delta == 0 || key.first !in work.entities) continue
            if (key.second != HERO_POWER_DAMAGE_BONUS && work.entity(key.first).number(key.second) == null) {
                if (skipUnsupported) continue
                throw RequiredInformation(ResolutionQuery.attributeKey(key.first, key.second), "光环差量需要当前 ${key.second}")
            }
            changes[key] = delta
        }
        changes.forEach { (key, delta) ->
            val entity = work.entity(key.first)
            val current = if (key.second == HERO_POWER_DAMAGE_BONUS) heroPowerDamageBonus(entity, work.auraContributions)
                else requireNotNull(entity.tags[key.second]).toInt()
            val value = Math.addExact(current, delta)
            work.set(key.first, key.second, value)
            if (key.second == HERO_POWER_DAMAGE_BONUS && "395" in work.entity(key.first).tags) work.set(key.first, "395", value)
        }
        work.auraContributions = next
        return battlecryChanged || changes.isNotEmpty()
    }
}
