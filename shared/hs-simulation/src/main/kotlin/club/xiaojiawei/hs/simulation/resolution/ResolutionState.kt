package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 单次结算的私有工作副本；只有完整结算结果才提交给会话。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class ResolutionState(
    private var origin: SimulationState,
    private val rules: RuleSet,
    private val skipUnsupported: Boolean,
) {
    val entities = LinkedHashMap(origin.entities)
    var auraContributions = origin.auraContributions
    var step = origin.step
    var currentPlayerId = origin.currentPlayerId
    var authorizedTrades = origin.authorizedTrades
    var recruit = origin.recruit
    var turn = origin.turn
    var nextEntityId = origin.nextEntityId
    var nextAbilityId = origin.nextAbilityId
    val random = ResolutionRandom(origin.randomState)
    var hasWaitingForager = entities.values.any(TavernForager::waiting)
    var onCardChanged: ((SimEntity?, SimEntity) -> Unit)? = null

    fun recordCombatEnchantment(target: SimEntityRef, enchantment: EnchantmentInstance) {
        origin = origin.withTavernCombatEnchantment(target, enchantment)
    }

    fun recordCombatMission(context: AbilityContext, remaining: Int?, completed: Boolean) {
        val ability = context.abilityInstanceId ?: return
        origin = origin.withTavernCombatMission(context.source, ability, TavernMissionProgress(remaining, completed))
    }

    fun freeze() = origin.copy(
        entities = entities, step = step, currentPlayerId = currentPlayerId, turn = turn,
        nextEntityId = nextEntityId, nextAbilityId = nextAbilityId, randomState = random.state,
        auraContributions = auraContributions,
        recruit = recruit, authorizedTrades = authorizedTrades,
    )

    fun entity(ref: SimEntityRef): SimEntity =
        entities[ref] ?: throw IllegalArgumentException("模拟实体不存在：$ref")

    fun isTavernPlayer(playerId: Int): Boolean = recruit?.let { it.playerId == playerId }
        ?: (entities.values.any { it.tags["CARDTYPE"] == "GAME" && it.tags["BACON_IN_COMBAT_PHASE"] == "1" } &&
                entities.values.any { it.tags["CARDTYPE"] == "PLAYER" && it.number("PLAYER_ID") == playerId })

    fun replace(next: SimEntity, refreshReadiness: Boolean = true) {
        val previous = entities[next.ref]
        val entity = if (previous?.turnState?.echoCopy == true && previous.zone == "HAND" && next.zone != "HAND") {
            val observed = next.ref as? SimEntityRef.Observed
            if (observed != null) {
                for (attachment in entities.values.filter { it.cardId == ECHO_ENCHANTMENT && it.zone == "PLAY" &&
                            it.number("ATTACHED") == observed.entityId }) {
                    entities[attachment.ref] = attachment.copy(tags = attachment.tags + mapOf("ZONE" to "GRAVEYARD", "ATTACHED" to "0"))
                }
            }
            next.copy(tags = next.tags + ("GHOSTLY" to "0"), turnState = next.turnState.copy(echoCopy = false))
        } else next
        if (!skipUnsupported && (recruit == null || entity.controllerId != recruit?.shopkeeperId) &&
            (previous == null || previous.cardId != entity.cardId)) {
            unsupportedCardIssue(entity.cardId, entity.ref, rules)?.let { throw UnsupportedCardRule(it) }
        }
        if (entity.zone == "PLAY" && entity.tags["CARDTYPE"] == "HERO" && previous?.zone == "PLAY" &&
            previous.controllerId == entity.controllerId && previous.tags["ARMOR"] != entity.tags["ARMOR"]
        ) {
            val before = previous.number("ARMOR")
            val after = entity.number("ARMOR")
            if (before != null && after != null && before != after) {
                val owner = entities.values.singleOrNull {
                    it.tags["CARDTYPE"] == "PLAYER" && it.number("PLAYER_ID") == entity.controllerId
                }
                if (owner != null) {
                    entities[owner.ref] = owner.copy(turnState = owner.turnState.copy(
                        heroArmorChanged = true,
                        heroGainedArmor = if (after > before) true else owner.turnState.heroGainedArmor,
                    ))
                }
            }
        }
        val beforeEntities = entities.values.toList()
        val nextEntities = beforeEntities.filterNot { it.ref == entity.ref } + entity
        entities[entity.ref] = if (refreshReadiness && recruit == null)
            AttackReadiness.refresh(entity, previous, nextEntities, beforeEntities) else entity
        if (refreshReadiness && (previous?.tags?.get("CARDTYPE") == "WEAPON" && previous.zone == "PLAY" ||
                entity.tags["CARDTYPE"] == "WEAPON" && entity.zone == "PLAY")) {
            for (owner in setOfNotNull(previous?.controllerId, entity.controllerId).filter { it == currentPlayerId }) {
                val hero = entities.values.singleOrNull {
                    it.zone == "PLAY" && it.controllerId == owner && it.tags["CARDTYPE"] == "HERO"
                } ?: continue
                val beforeHero = beforeEntities.singleOrNull { it.ref == hero.ref }
                entities[hero.ref] = AttackReadiness.refresh(hero, beforeHero, entities.values, beforeEntities)
            }
        }
        onCardChanged?.invoke(previous, entities.getValue(entity.ref))
        if (previous == null) return
        if (previous.zone != "PLAY" || entity.zone != "PLAY" ||
            previous.tags["CARDTYPE"] != "WEAPON" || entity.tags["CARDTYPE"] != "WEAPON" ||
            entity.controllerId != currentPlayerId || previous.controllerId != entity.controllerId) return
        val before = previous.number("ATK") ?: return
        val after = entity.number("ATK") ?: return
        if (before == after) return
        // 当前玩家的武器攻击是英雄攻击的一部分，附魔和光环均通过这一属性入口同步差量。
        val hero = entities.values.singleOrNull { it.zone == "PLAY" && it.controllerId == entity.controllerId && it.tags["CARDTYPE"] == "HERO" }
            ?: throw RequiredInformation("hero:${entity.controllerId}", "武器攻击变化需要当前玩家英雄")
        val attack = hero.tags["ATK"]?.toInt()
            ?: throw RequiredInformation(ResolutionQuery.attributeKey(hero.ref, "ATK"), "武器攻击变化需要英雄攻击力")
        entities[hero.ref] = hero.copy(tags = hero.tags + ("ATK" to Math.addExact(attack, after - before).toString()))
    }

    fun set(ref: SimEntityRef, tag: String, value: String, refreshReadiness: Boolean = true) {
        val entity = entity(ref)
        replace(entity.copy(tags = entity.tags + (tag to value)), refreshReadiness)
    }

    fun set(ref: SimEntityRef, tag: String, value: Int) = set(ref, tag, value.toString())

    fun newReference(): SimEntityRef = SimEntityRef.Generated(nextEntityId++)

    fun instantiate(
        owner: SimEntityRef, definitions: List<AbilityDefinition>,
        origin: AbilityOriginEnum = AbilityOriginEnum.INTRINSIC, source: SimEntityRef? = null,
    ): List<AbilityInstance> = definitions.map { definition ->
        val sequence = nextAbilityId++
        AbilityInstance(sequence, definition, owner, origin, source, sequence)
    }

    fun zone(playerId: Int, zone: String): List<SimEntity> =
        entities.values.filter { it.controllerId == playerId && it.zone == zone }

    fun compact(playerId: Int, zone: String) {
        val cards = this.zone(playerId, zone).filter {
            zone != "PLAY" || it.tags["CARDTYPE"] in setOf("MINION", "LOCATION")
        }
        if (zone == "HAND" && cards.size > 1 && (cards.any { (it.position ?: 0) <= 0 } ||
            cards.map { it.position }.distinct().size != cards.size)) {
            // 剩余牌之间的先后顺序未知，不能用实体遍历顺序补造流放位置。
            cards.filter { "ZONE_POSITION" in it.tags }.forEach { replace(it.copy(tags = it.tags - "ZONE_POSITION")) }
            return
        }
        cards.sortedBy { it.position ?: Int.MAX_VALUE }.forEachIndexed { index, card -> set(card.ref, "ZONE_POSITION", index + 1) }
    }
}

internal fun combatKeyword(entity: SimEntity, tag: String, entities: Collection<SimEntity>): Boolean =
    entity.number(tag)?.let { it > 0 } == true || entity.tags["CARDTYPE"] == "HERO" && entities.any {
        it.zone == "PLAY" && it.controllerId == entity.controllerId && it.tags["CARDTYPE"] == "WEAPON" &&
            it.number(tag)?.let { value -> value > 0 } == true
    }

internal fun attackLimit(entity: SimEntity, entities: Collection<SimEntity>): Int = when {
    combatKeyword(entity, "MEGA_WINDFURY", entities) -> 4
    combatKeyword(entity, "WINDFURY", entities) -> 2
    else -> 1
}
