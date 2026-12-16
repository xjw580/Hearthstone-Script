package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 新卡牌结算服务；真实观测只在入口导入，分支始终使用独立模拟状态。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class DefaultSimulationService : SimulationService {
    override fun importSnapshot(observation: GameSnapshot, rules: RuleSet): SimulationImportResult =
        importSnapshot(observation, rules, false)

    override fun open(observation: GameSnapshot, rules: RuleSet, options: SimulationOptions): SimulationOpenResult =
        when (val imported = importSnapshot(
            observation, rules, options.skipUnsupported, options.initialTavernPool, options.initialCostsBeforeAuras
        )) {
            is SimulationImportResult.Imported -> SimulationOpenResult.Opened(
                Session(
                    imported.state.copy(randomState = options.seed), rules, options, null
                )
            )

            is SimulationImportResult.PendingInformation -> SimulationOpenResult.PendingInformation(imported.request)
            is SimulationImportResult.Unsupported -> SimulationOpenResult.Unsupported(imported.issue)
        }

    private fun importSnapshot(
        observation: GameSnapshot,
        rules: RuleSet,
        skipUnsupported: Boolean,
        pool: TavernPool? = null,
        costsBeforeAuras: Map<EntityId, Int> = emptyMap()
    ): SimulationImportResult {
        val recruit = if (observation.gameType == "GT_BATTLEGROUNDS") try {
            TavernRecruit.import(observation, rules).copy(pool = pool)
        } catch (required: RequiredInformation) {
            return SimulationImportResult.PendingInformation(InformationRequest(required.key, required.description))
        } catch (unsupported: UnsupportedMechanic) {
            return SimulationImportResult.Unsupported(
                SimulationIssue(
                    "TAVERN_RECRUIT_UNSUPPORTED", unsupported.feature
                )
            )
        } else null
        val observedEntities =
            recruit?.let { TavernRecruit.participants(observation, it) } ?: observation.entities.values
        val recruitPlayer = recruit?.let { observation.player(it.playerId).entity }
        val blueTrackers = recruitPlayer?.let { TavernDeepBlues.trackers(observedEntities, it) }.orEmpty()
        val deepBluesPlayed =
            recruit?.let { TavernDeepBlues.importedCount(observedEntities, it.playerId, blueTrackers, rules) }
        val spellsCast = recruitPlayer?.let { TavernSpellCount.imported(it, observedEntities, rules) }
        val gemTracker = recruitPlayer?.let { TavernBloodGems.tracker(observedEntities, it) }
        val fodderTracker = recruitPlayer?.let { TavernDemonFodder.tracker(observedEntities, it) }
        val gemBonuses = recruitPlayer?.let { TavernBloodGems.importedBonuses(it, gemTracker) }.orEmpty()
        val battlecryBoons = observedEntities.filter { BattlecryAuras.isBoon(it, recruitPlayer) }
        val growth = observedEntities.mapNotNull { entity ->
            val target = observation.entities[entity.attachedEntityId]
            val enchantment =
                TavernDragonGrowth.observed(entity, target) ?: TavernPrizeDiscount.observed(entity, target, rules)
            enchantment?.let { entity to it }
        }.toMap()
        val growthByTarget = growth.entries.groupBy { it.key.attachedEntityId }
        val additionalBattlecries =
            recruitPlayer?.tags?.let { (it[BattlecryAuras.additionalTag] ?: it["1126"])?.toInt() }
        if (additionalBattlecries != null && additionalBattlecries < battlecryBoons.size) return SimulationImportResult.PendingInformation(
            InformationRequest(
                "tavern:additional-battlecries", "需要玩家当前的额外战吼次数与仍然生效的布莱恩的好戏附魔"
            )
        )
        val active = if (recruit == null) observedEntities else observedEntities.filter { entity ->
            entity.controllerId == recruit.playerId && !(entity.zone == ZoneEnum.SETASIDE && entity.id in recruit.choiceDisplays) && !TavernTimewarp.displays(
                recruit.timewarpOffer,
                entity.id
            ) && !TavernTrinkets.displayed(
                recruit.trinketOffer, SimEntityRef.Observed(entity.id), entity.tags["ZONE"]
            )
        }
        val echoAttachments = if (recruit == null) observedEntities.filter { entity ->
            entity.cardId == ECHO_ENCHANTMENT && entity.cardType == CardTypeEnum.ENCHANTMENT && entity.zone == ZoneEnum.PLAY && observation.entities[entity.attachedEntityId]?.zone == ZoneEnum.HAND
        } else emptyList()
        val echoTargets = echoAttachments.mapNotNull { it.attachedEntityId }.toSet()
        if (!skipUnsupported && recruit == null) {
            val ambiguous = observedEntities.firstOrNull { entity ->
                entity.zone == ZoneEnum.HAND && entity.tags["GHOSTLY"] == "1" && entity.id !in echoTargets && (entity.tags["ECHO"]
                    ?: rules.find(entity.cardId)?.baseTags?.get("ECHO")) == "1"
            }
            if (ambiguous != null) return SimulationImportResult.PendingInformation(
                InformationRequest(
                    "echo-enchantment:${ambiguous.id}", "需要临时手牌的附魔来源以确定是否为回响复制"
                )
            )
        }
        val unsupported = if (skipUnsupported) null else active.firstNotNullOfOrNull { entity ->
            val definition = rules.find(entity.cardId)
            val activeAttachment =
                entity.cardType == CardTypeEnum.ENCHANTMENT && entity.zone == ZoneEnum.PLAY && entity.attachedEntityId != null
            val painAura = if (entity.cardId == "BG37_007e") observation.entities[entity.attachedEntityId]?.let {
                (it.cardId == "BG37_007" || it.cardId == "BG37_007_G") && !it.isSilenced
            } == true else false
            if (activeAttachment && entity !in growth && entity !== gemTracker && entity !== fodderTracker && entity !in blueTrackers && entity !in echoAttachments && entity !in battlecryBoons && !painAura && !TavernMechs.automatonTracker(
                    entity,
                    observation
                ) && !TavernAberrations.tracker(
                    entity, observation
                ) && !BattlecryAuras.importsTracker(
                    entity,
                    observation,
                    rules
                ) && (recruit == null || !TavernShopBonuses.importsTracker(
                    entity,
                    observation,
                    recruit.playerId
                ) && !TavernDragonDiscounts.isTracker(
                    entity,
                    observation,
                    recruit.playerId
                ) && !TavernStoneSlab.isTracker(entity, observation, recruit.playerId) && !TavernRefresh.importsTracker(
                    entity,
                    observation,
                    recruit
                ) && !TavernShop.importsGoldTracker(
                    entity, observation, recruit.playerId
                ))
            ) {
                SimulationIssue(
                    "DYNAMIC_ENCHANTMENT_NOT_IMPORTED",
                    "观测包含尚未恢复的附魔实例及来源，不能把当前属性视为完整能力状态",
                    entity.cardId
                )
            } else if ((entity.tags["CLEAVE"]?.toIntOrNull()
                    ?: 0) > (if (entity.isSilenced) 0 else definition?.baseTags?.get("CLEAVE")?.toIntOrNull() ?: 0)
            ) {
                SimulationIssue("DYNAMIC_ENCHANTMENT_NOT_IMPORTED", "观测包含尚未恢复来源的顺劈", entity.cardId)
            } else if (definition != null && !entity.isSilenced) {
                val missing = listOf(
                    Triple("DEATHRATTLE", entity.isDeathrattle, AbilityKindEnum.DEATHRATTLE),
                    Triple("TRIGGER_VISUAL", entity.isTriggerVisual, AbilityKindEnum.TRIGGER),
                    Triple("AURA", entity.isAura, AbilityKindEnum.AURA)
                ).firstOrNull { (_, present, kind) ->
                        present && definition.abilities.none { it.kind == kind } && growthByTarget[entity.id].orEmpty()
                            .none { (_, enchantment) -> enchantment.abilities.any { it.kind == kind } }
                    }
                missing?.let {
                    SimulationIssue(
                        "DYNAMIC_ABILITY_NOT_IMPORTED",
                        "观测存在未由卡牌规则解释的当前能力：${it.first}；需要恢复授予来源与实例",
                        entity.cardId
                    )
                }
            } else null
        }
        if (unsupported != null) return SimulationImportResult.Unsupported(unsupported)

        if (!skipUnsupported) active.firstNotNullOfOrNull {
            unsupportedCardIssue(it.cardId, SimEntityRef.Observed(it.id), rules)
        }?.let { return SimulationImportResult.Unsupported(it) }

        var nextAbility = 1L
        val entities: Map<SimEntityRef, SimEntity> = observedEntities.associate { observed ->
            val ref = SimEntityRef.Observed(observed.id)
            val displayedChoice =
                recruit != null && observed.zone == ZoneEnum.SETASIDE && observed.id in recruit.choiceDisplays
            val card = if (displayedChoice) null else rules.find(observed.cardId)
            val abilities = card?.abilities.orEmpty().map { definition ->
                AbilityInstance(
                    nextAbility++,
                    definition,
                    ref,
                    enabled = !observed.isSilenced,
                    acquiredOrder = null,
                    memory = emptyMap()
                )
            }
            val scriptStats = if (observation.gameType == "GT_BATTLEGROUNDS") TavernRecruit.observedScriptStats(
                card, observed.tags
            ) else emptyMap()
            val observedTags =
                if (recruit != null && observed.cardType == CardTypeEnum.MINION && card != null) card.baseTags.filterKeys {
                    it in setOf(
                        "PREMIUM", "TECH_LEVEL", "BATTLECRY", "BACON_TRIPLE_UPGRADE_MINION_ID", "4503"
                    )
                } + scriptStats + observed.tags
                else card?.baseTags.orEmpty()
                    .filterKeys { it == "4254" || it == "TECH_LEVEL" } + scriptStats + observed.tags
            val tags = when (observed.cardType) {
                CardTypeEnum.PLAYER -> {
                    val base =
                        if (observed.id == recruitPlayer?.id) observed.tags + gemBonuses + TavernDemonFodder.imported(
                            fodderTracker
                        ) else observed.tags
                    val tracker =
                        observedEntities.singleOrNull { it.cardId == "BG_TTN_401pe" && it.zone == ZoneEnum.PLAY && it.attachedEntityId == observed.id }
                    val withDiscardHistory =
                        if (recruit != null || observedEntities.any { it.tags["BACON_IN_COMBAT_PHASE"] == "1" }) base + TavernAberrations.importPlayer(
                            observed,
                            observedEntities
                        ) else base
                    tracker?.let(TavernMechs::trackerCount)
                        ?.let { withDiscardHistory + (TavernMechs.automatonCount to it.toString()) }
                        ?: withDiscardHistory
                }

                CardTypeEnum.HERO -> observed.tags + mapOf(
                    "DAMAGE" to observed.damage.toString(), "ARMOR" to observed.armor.toString()
                )

                CardTypeEnum.MINION, CardTypeEnum.WEAPON, CardTypeEnum.LOCATION -> {
                    val frenzy = observed.tags["1637"]?.let { mapOf("FRENZY" to it) }.orEmpty()
                    val resilient = observed.tags["4983"]?.let { mapOf("KEYWORD_RESILIENT" to it) }.orEmpty()
                    val keywords =
                        if (recruit != null && observed.cardType == CardTypeEnum.MINION) TavernRecruit.observedBonusKeywords(
                            card,
                            observed
                        ) else emptyMap()
                    TavernMission.importedStats(
                        card, observed.tags
                    ) + frenzy + resilient + keywords + observedTags + TavernAberrations.importedStats(
                        observed,
                        card
                    ) + ("DAMAGE" to observed.damage.toString())
                }

                CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL -> if (recruit != null && observed.controllerId == recruit.playerId && card != null && TavernBloodGems.isGem(
                        observed.cardId
                    )
                ) {
                    observed.tags + TavernBloodGems.importedStats(
                        observed,
                        card,
                        gemBonuses
                    ) + TavernBloodGems.importedSchool(observed, observed.creatorId?.let(observation.entities::get))
                } else card?.baseTags?.get("SECRET")?.let { mapOf("SECRET" to it) + observedTags } ?: observedTags

                else -> TavernDragonDiscounts.importedTags(observed, rules) + observedTags
            }
            val printedCleave = card?.baseTags?.get("CLEAVE")
                ?: "0".takeIf { card != null && card.unsupportedFeatures.isEmpty() && observed.cardType == CardTypeEnum.MINION }
            val combatTags =
                if (printedCleave == null) tags else tags + ("CLEAVE" to if (observed.isSilenced) "0" else printedCleave)
            val printedOverload = card?.baseTags?.get("HAS_OVERLOAD") ?: card?.baseTags?.get("OVERLOAD")?.let {
                if (it.toInt() > 0) "1" else "0"
            }
            val cardTags =
                if (printedOverload == null) combatTags else mapOf("HAS_OVERLOAD" to printedOverload) + combatTags
            val printedEcho = card?.baseTags?.get("ECHO")
            val playTags =
                if (printedEcho == null) cardTags else mapOf("ECHO" to if (observed.isSilenced) "0" else printedEcho) + cardTags
            val blueStats =
                if (deepBluesPlayed != null && observed.controllerId == recruit?.playerId && observed.zone in setOf(
                        ZoneEnum.HAND,
                        ZoneEnum.PLAY
                    )
                ) TavernDeepBlues.stats(card, rules, deepBluesPlayed) else emptyMap()
            val merged = TavernDeepBlues.displayed(playTags, blueStats)
            val display = if (recruit != null && observed.controllerId == recruit.playerId && observed.zone in setOf(
                    ZoneEnum.HAND, ZoneEnum.PLAY
                )
            ) TavernSpellCount.displayed(card, rules, merged, spellsCast)
            else if (observed.id == recruitPlayer?.id && spellsCast != null) merged + (TavernSpellCount.tag to spellsCast.toString())
            else merged
            val boons = if (observed.id == recruitPlayer?.id) battlecryBoons.map {
                BattlecryAuras.restoreBoon(
                    it,
                    nextAbility++
                )
            } else emptyList()
            val growthEnchantments =
                growthByTarget[observed.id].orEmpty().sortedBy { it.key.id }.map { (tracker, definition) ->
                    EnchantmentInstance(
                        nextAbility++, tracker.creatorId?.let(SimEntityRef::Observed), definition, tracker.id.toLong()
                    )
                }
            val growthAbilities = growthEnchantments.flatMap { enchantment ->
                enchantment.definition.abilities.map { definition ->
                    AbilityInstance(
                        nextAbility++,
                        definition,
                        ref,
                        AbilityOriginEnum.GRANTED,
                        enchantment.source,
                        acquiredOrder = enchantment.acquiredOrder,
                        enchantmentId = enchantment.id
                    )
                }
            }
            val withBoons =
                if (boons.isEmpty()) display else display + (BattlecryAuras.additionalTag to (additionalBattlecries
                    ?: boons.size).toString())
            ref to SimEntity(
                ref,
                observed.cardId.ifEmpty { null },
                withBoons,
                abilities + growthAbilities,
                enchantments = boons + growthEnchantments,
                turnState = EntityTurnState(echoCopy = observed.id in echoTargets),
                unknownKeywordOrigins = AuraResolver.sourceTrackedKeywords.filter { (tags[it]?.toIntOrNull() ?: 0) > 0 }
                    .toSet())
        }
        val trades = if (recruit == null) observation.currentPlayerId?.let { owner ->
            LegalActions.available(observation, owner).filterIsInstance<GameAction.Trade>()
                .map { SimEntityRef.Observed(it.entityId) }
        }.orEmpty() else emptyList()
        val state = SimulationState(
            observation.version,
            entities,
            observation.currentPlayerId,
            observation.step,
            observation.turn.takeIf { it > 0 },
            nextAbilityId = nextAbility,
            ruleVersion = rules.version,
            recruit = recruit?.copy(deepBluesPlayed = deepBluesPlayed),
            authorizedTrades = trades
        )
        return try {
            val contributions = AuraResolver.contributions(state, skipUnsupported)
            val unknown = contributions.firstOrNull { contribution ->
                contribution.modifiers.any { (tag, amount) -> tag in AuraResolver.sourceTrackedKeywords && amount != 0 }
            }
            if (unknown != null && !skipUnsupported) {
                val tag =
                    unknown.modifiers.entries.first { it.key in AuraResolver.sourceTrackedKeywords && it.value != 0 }.key
                SimulationImportResult.Unsupported(
                    SimulationIssue(
                        "KEYWORD_AURA_PROVENANCE_NOT_IMPORTED",
                        "观测未恢复关键字光环的独立来源：${unknown.source} -> ${unknown.target}/$tag",
                        state.entity(unknown.source)?.cardId
                    )
                )
            } else SimulationImportResult.Imported(
                state.copy(
                    entities = restoreObservedCosts(state, contributions, costsBeforeAuras),
                    auraContributions = contributions
                )
            )
        } catch (required: RequiredInformation) {
            SimulationImportResult.PendingInformation(InformationRequest(required.key, required.description))
        } catch (unsupported: UnsupportedMechanic) {
            SimulationImportResult.Unsupported(SimulationIssue("IMPORT_UNSUPPORTED", unsupported.feature))
        }
    }

    private fun restoreObservedCosts(
        state: SimulationState, contributions: List<AuraContribution>, costsBeforeAuras: Map<EntityId, Int>,
    ): Map<SimEntityRef, SimEntity> {
        val restored = mutableMapOf<SimEntityRef, SimEntity>()
        val costModifiers = contributions.filter { "COST" in it.modifiers }.groupBy { it.target }
        for ((target, modifiers) in costModifiers) {
            val entity = state.entities.getValue(target)
            val buyButton =
                state.recruit?.let { recruit -> recruit.actionId(target) in recruit.buyButtons.values } == true
            if (!buyButton && entity.zone != "HAND") continue
            val cost = entity.tags["COST"]?.toInt() ?: throw RequiredInformation(
                ResolutionQuery.attributeKey(target, "COST"), "缺少受光环影响的当前费用"
            )
            val minimum = if (entity.turnState.echoCopy && cost == 1) 1 else 0
            val discount = modifiers.sumOf { it.modifiers.getValue("COST") }
            if (cost != minimum || discount >= 0) continue
            val before = costsBeforeAuras[(target as SimEntityRef.Observed).entityId]
                ?: throw RequiredInformation("cost-before-aura:$target", "需要实体受光环前的费用以还原已达到下限的减费")
            val raw = before.toLong() + discount
            if (before < 0 || raw.coerceAtLeast(minimum.toLong()) != cost.toLong()) throw UnsupportedMechanic("光环前费用与当前费用不符：$target")
            restored[target] = entity.copy(tags = entity.tags + ("COST" to raw.toString()))
        }
        return if (restored.isEmpty()) state.entities else state.entities + restored
    }

    override fun create(state: SimulationState, rules: RuleSet, options: SimulationOptions): SimulationSession =
        Session(
            state.copy(randomState = options.seed),
            rules,
            options,
            if (options.skipUnsupported) null else state.entities.values.firstNotNullOfOrNull {
                if (state.recruit != null && (it.controllerId != state.recruit?.playerId || TavernTimewarp.displays(
                        state.recruit?.timewarpOffer, (it.ref as? SimEntityRef.Observed)?.entityId
                    ) || it.zone == "SETASIDE" && (it.ref as? SimEntityRef.Observed)?.let { ref ->
                        ref.entityId in state.recruit!!.choiceDisplays
                    } == true || TavernTrinkets.displayed(state.recruit?.trinketOffer, it.ref, it.zone))
                ) null
                else unsupportedCardIssue(it.cardId, it.ref, rules)
            })

    private class Session(
        initial: SimulationState,
        private val rules: RuleSet,
        private val options: SimulationOptions,
        private val unsupported: SimulationIssue?,
    ) : SimulationSession {
        private var current = initial
        private var request = 0L
        override val state: SimulationState get() = current

        override fun fork(): SimulationSession = Session(current, rules, options, unsupported)

        override fun forkForPlanning(seed: Long): SimulationOpenResult = SimulationOpenResult.Opened(
            Session(
                current.copy(randomState = seed),
                rules,
                options.copy(seed = seed, randomMode = RandomModeEnum.SAMPLE, traceEnabled = false),
                unsupported
            )
        )

        override fun candidates(playerId: Int): CandidateResult =
            unsupported?.let { CandidateResult.Unsupported(it) } ?: try {
                val recruit = current.recruit
                val actions =
                    if (recruit == null) ActionCandidates(current, rules, options.skipUnsupported).all(playerId)
                    else if ((current.step == "MAIN_START_TRIGGERS" || current.step == "MAIN_READY" && current.turn == 1) && current.currentPlayerId == playerId && recruit.playerId == playerId && recruit.trinketOffer == null && recruit.timewarpOffer == null && recruit.actions == null && !current.hasTerminalPlayState()) listOf(
                        SimulationAction.StartRecruit(playerId)
                    )
                    else if (recruit.playerId == playerId && !current.hasTerminalPlayState()) TavernRecruit.candidates(
                        current,
                        rules,
                        options.skipUnsupported
                    ).map(SimulationAction::Recruit)
                    else emptyList()
                CandidateResult.Available(actions)
            } catch (required: RequiredInformation) {
                CandidateResult.PendingInformation(InformationRequest(required.key, required.description))
            } catch (unsupported: UnsupportedMechanic) {
                CandidateResult.Unsupported(SimulationIssue("CANDIDATES_UNSUPPORTED", unsupported.feature))
            }

        override fun resolveRoot(action: GameAction, budget: SimulationBudget): ResolutionResult {
            if (current.recruit != null) return resolve(SimulationAction.Recruit(action), budget)
            unsupported?.let { return ResolutionResult.Unsupported(it) }
            if (current.hasTerminalPlayState()) {
                if (current.ruleVersion != null && current.ruleVersion != rules.version) return ResolutionResult.Unsupported(
                    SimulationIssue(
                        "RULE_VERSION_CHANGED", "模拟状态所属规则版本与会话不同"
                    )
                )
                return ResolutionResult.Unsupported(SimulationIssue("GAME_OVER", "玩家已处于终局状态"))
            }
            val converted = try {
                when (action) {
                    is GameAction.PlayCard -> {
                        val source = SimEntityRef.Observed(action.entityId)
                        return resolve(budget) {
                            startRootPlay(
                                source,
                                action.targetEntityIds,
                                action.position,
                                action.magneticTargetEntityId?.let(SimEntityRef::Observed)
                            )
                        }
                    }

                    is GameAction.UsePower -> {
                        if (action.abilityEntityId != null) unsupportedRootAction("随从子能力尚未建模")
                        val source = SimEntityRef.Observed(action.entityId)
                        val card = current.entity(source)
                            ?: throw IllegalArgumentException("真实动作来源不属于当前观测：$source")
                        if (rules.find(card.cardId) == null) unsupportedRootAction("动作卡牌缺少规则：${card.cardId}")
                        val targets =
                            rootSelections(card, setOf(AbilityKindEnum.ACTIVATED), listOfNotNull(action.targetEntityId))
                        SimulationAction.UsePower(source, targets)
                    }

                    is GameAction.Trade -> SimulationAction.Trade(SimEntityRef.Observed(action.entityId))
                    is GameAction.Attack -> SimulationAction.Attack(
                        SimEntityRef.Observed(action.attackerId), SimEntityRef.Observed(action.targetId)
                    )

                    is GameAction.EndTurn -> return resolve(budget) { startEndTurn() }
                    else -> return ResolutionResult.Unsupported(
                        SimulationIssue(
                            "ACTION_NOT_MODELED", "当前结算引擎未实现此动作：${action.javaClass.simpleName}"
                        )
                    )
                }
            } catch (unsupported: UnsupportedCardRule) {
                return ResolutionResult.Unsupported(unsupported.issue)
            }
            return resolve(converted, budget)
        }

        override fun resolve(action: SimulationAction, budget: SimulationBudget): ResolutionResult =
            resolve(budget) { start(action) }

        private fun resolve(budget: SimulationBudget, start: ResolutionMachine.() -> Unit): ResolutionResult {
            if (current.ruleVersion != null && current.ruleVersion != rules.version) return ResolutionResult.Unsupported(
                SimulationIssue(
                    "RULE_VERSION_CHANGED", "模拟状态所属规则版本与会话不同"
                )
            )
            unsupported?.let { return ResolutionResult.Unsupported(it) }
            if (current.hasTerminalPlayState()) return ResolutionResult.Unsupported(
                SimulationIssue("GAME_OVER", "玩家已处于终局状态")
            )
            val ticket = ++request
            val transaction = ResolutionMachine(current, rules, options) { completed ->
                if (ticket == request) current = completed
            }
            transaction.start()
            return transaction.run(budget)
        }
    }
}

internal fun rootSelections(
    card: SimEntity,
    kinds: Set<AbilityKindEnum>,
    targets: List<Int>,
    reference: (Int) -> SimEntityRef = SimEntityRef::Observed
): ActionSelections {
    val specs = card.targetSpecs(kinds)
    if (specs.isEmpty()) {
        if (targets.isNotEmpty()) unsupportedRootAction("当前卡牌规则没有声明指向目标：${card.cardId}")
        return ActionSelections()
    }
    if (specs.size == 1) return ActionSelections(mapOf(specs.single().key to targets.map(reference)))
    if (specs.any { it.minCount != 1 || it.maxCount != 1 } || targets.size != specs.size) unsupportedRootAction("目标列表无法唯一对应规则声明的目标槽：${card.cardId}")
    return ActionSelections(specs.mapIndexed { index, spec ->
        spec.key to listOf(reference(targets[index]))
    }.toMap())
}

internal fun unsupportedRootAction(message: String): Nothing =
    throw UnsupportedCardRule(SimulationIssue("ROOT_ACTION_UNSUPPORTED", message))

internal fun tradeCost(entity: SimEntity, definition: CardRuleDefinition): Int {
    val value = entity.tags["DECK_ACTION_COST"] ?: entity.tags["TRADE_COST"] ?: definition.baseTags["DECK_ACTION_COST"]
    ?: throw RequiredInformation(
        ResolutionQuery.attributeKey(entity.ref, "DECK_ACTION_COST"), "交易需要当前牌库动作费用"
    )
    return value.toIntOrNull()?.takeIf { it >= 0 } ?: throw UnsupportedMechanic("交易费用必须为非负整数")
}

internal fun SimEntity.targetSpecs(kinds: Set<AbilityKindEnum>): List<TargetSpec> =
    abilities.filter { it.enabled && it.definition.kind in kinds }.flatMap { it.definition.targets }
        .distinctBy { it.key }

/**
 * 根据能力目标声明生成候选；不通过执行效果来猜测卡牌的指向性。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class ActionCandidates(
    private val state: SimulationState, private val rules: RuleSet, private val skipUnsupported: Boolean = false
) {
    fun all(playerId: Int): List<SimulationAction> {
        if (state.currentPlayerId != playerId || state.step != "MAIN_ACTION" || state.hasTerminalPlayState()) return emptyList()
        val result = mutableListOf<SimulationAction>()
        val player = state.player(playerId)
        for (entity in state.entities.values) {
            if (entity.controllerId != playerId) continue
            try {
                val type = entity.tags["CARDTYPE"]
                val canPlay = entity.zone == "HAND" && type in setOf("MINION", "SPELL", "WEAPON", "LOCATION")
                val canActivate =
                    entity.zone == "PLAY" && type in setOf("HERO_POWER", "LOCATION") && (entity.number("EXHAUSTED")
                        ?: 0) <= 0 && entity.tags["LOCATION_ACTION_COOLDOWN"] != "1"
                if (canPlay || canActivate) {
                    val definition = rules.find(entity.cardId) ?: continue
                    if (definition.unsupportedFeatures.isNotEmpty()) continue
                    val observed = entity.ref as? SimEntityRef.Observed
                    if (canPlay && observed != null && observed in state.authorizedTrades) {
                        val owner = player ?: throw RequiredInformation("player:$playerId", "交易需要玩家实体")
                        val cost = tradeCost(entity, definition)
                        if (known(
                                owner,
                                "NUM_CARDS_IN_DECK"
                            ) > 0 && (cost == 0 || owner.availableMana() >= cost)
                        ) result += SimulationAction.Trade(observed)
                    }
                    if (canPlay && !SecretZone.canPlay(entity, state, rules)) continue
                    val boardCard = canPlay && type in setOf("MINION", "LOCATION")
                    val needsSpace = canPlay && (boardCard || definition.requiresBoardSpace)
                    val boardSize = if (needsSpace) state.boardSize(playerId) else 0
                    val magnetic = if (boardCard) MagneticPlay.targets(state, entity, definition) else emptyMap()
                    if (needsSpace && boardSize >= 7 && magnetic.isEmpty()) continue
                    val cost = if (canActivate && type == "LOCATION") 0 else known(entity, "COST")
                    if (cost > 0) {
                        val owner = player ?: throw RequiredInformation("player:$playerId", "缺少玩家实体")
                        if (cost > owner.availableMana()) continue
                    }
                    val kinds = if (canActivate) setOf(AbilityKindEnum.ACTIVATED) else playAbilityKinds(
                        entity, player, state.entities.values
                    )
                    val pendingCostOf = entity.ref.takeIf { cost > 0 }
                    for (selected in selections(entity, entity.targetSpecs(kinds), pendingCostOf)) {
                        when {
                            boardCard -> for (position in if (boardSize >= 7) magnetic.keys else (0..boardSize)) result += SimulationAction.PlayCard(
                                entity.ref, selected, position
                            )

                            canPlay -> result += SimulationAction.PlayCard(entity.ref, selected)
                            else -> result += SimulationAction.UsePower(entity.ref, selected)
                        }
                    }
                }
                if (entity.zone != "PLAY" || type !in setOf("HERO", "MINION") || known(
                        entity,
                        "ATK"
                    ) <= 0 || !AttackReadiness.canAttack(entity, state.entities.values)
                ) continue
                val attacks = known(entity, "NUM_ATTACKS_THIS_TURN")
                val attackLimit = attackLimit(entity, state.entities.values)
                if (attacks >= attackLimit) continue
                val enemies = state.entities.values.filter {
                    it.controllerId != null && it.controllerId != playerId && it.zone == "PLAY" && it.tags["CARDTYPE"] in setOf(
                        "HERO",
                        "MINION"
                    ) && (it.number("STEALTH") ?: 0) <= 0 && it.number("IMMUNE")
                        ?.let { it > 0 } != true && (it.number("DORMANT")
                        ?: 0) <= 0 && it.tags["CANT_BE_ATTACKED"] != "1"
                }
                val taunts =
                    enemies.filter { it.number("TAUNT")?.let { it > 0 } == true && it.tags["CARDTYPE"] == "MINION" }
                for (target in if (taunts.isEmpty()) enemies else taunts) {
                    if (target.tags["CARDTYPE"] == "HERO" && !AttackReadiness.canAttackHero(
                            entity, state.entities.values
                        )
                    ) continue
                    result += SimulationAction.Attack(entity.ref, target.ref)
                }
            } catch (missing: RequiredInformation) {
                if (!skipUnsupported) throw missing
            } catch (unsupported: UnsupportedMechanic) {
                if (!skipUnsupported) throw unsupported
            }
        }
        result += SimulationAction.EndTurn(playerId)
        return result
    }

    private fun known(entity: SimEntity, tag: String): Int = entity.number(tag) ?: throw RequiredInformation(
        ResolutionQuery.attributeKey(entity.ref, tag),
        "候选查询缺少 $tag"
    )

    fun selections(
        entity: SimEntity, specs: List<TargetSpec>, pendingCostOf: SimEntityRef? = null
    ): List<ActionSelections> {
        var combinations = listOf(emptyMap<String, List<SimEntityRef>>())
        val query = ResolutionQuery(
            state,
            AbilityContext(state, entity.ref, requireNotNull(entity.controllerId)),
            emptyMap(),
            pendingCostOf = pendingCostOf
        ) { _, _, _ -> throw IllegalArgumentException("玩家目标声明不能使用随机选择器") }
        for (spec in specs) {
            val candidates = query.select(spec.candidates).filter { ref ->
                state.entity(ref)?.let {
                    if (state.recruit == null) isEligibleActionTarget(entity, it)
                    else it.ref != entity.ref && it.number("DORMANT") != 1 && it.number("UNTOUCHABLE") != 1
                } == true
            }
            val variants = mutableListOf<List<SimEntityRef>>()
            val minimum = spec.minimumFor(candidates.size)
            fun enumerate(start: Int, picked: List<SimEntityRef>) {
                if (picked.size in minimum..spec.maxCount) variants += picked
                if (picked.size == spec.maxCount) return
                for (i in start until candidates.size) enumerate(i + 1, picked + candidates[i])
            }
            enumerate(0, emptyList())
            combinations = combinations.flatMap { prefix -> variants.map { prefix + (spec.key to it) } }
        }
        return combinations.map(::ActionSelections)
    }
}

/**
 * 玩家指定目标的可选性；随机和群体效果不使用此限制。
 * @author 肖嘉威
 * @date 2026/11/6 01:19
 */
internal fun isEligibleActionTarget(source: SimEntity, target: SimEntity): Boolean {
    fun hasFlag(tag: String) = (target.number(tag) ?: 0) > 0
    if (source.zone == "HAND" && source.ref == target.ref) return false
    if (hasFlag("DORMANT") || hasFlag("UNTOUCHABLE")) return false
    val opponent = target.controllerId != null && target.controllerId != source.controllerId
    if (opponent && (hasFlag("STEALTH") || hasFlag("IMMUNE") || hasFlag("CANT_BE_TARGETED_BY_OPPONENTS"))) return false
    return when (source.tags["CARDTYPE"]) {
        "SPELL" -> !hasFlag("CANT_BE_TARGETED_BY_SPELLS") && !hasFlag("ELUSIVE")
        "HERO_POWER" -> !hasFlag("CANT_BE_TARGETED_BY_HERO_POWERS") && !hasFlag("ELUSIVE")
        else -> true
    }
}

/**
 * 已观测到的玩家终局状态。
 */
private fun SimulationState.hasTerminalPlayState(): Boolean = entities.values.any {
    (recruit == null || it.tags["CARDTYPE"] == "PLAYER" && it.number("PLAYER_ID") == recruit?.playerId) && "PLAYER_ID" in it.tags && when (it.tags["PLAYSTATE"]) {
        "WON", "LOST", "TIED", "CONCEDED" -> true
        else -> false
    }
}
