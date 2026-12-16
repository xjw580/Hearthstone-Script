package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆招募视角与客户端动作映射
 * @author 肖嘉威
 * @date 2026/11/21 13:53
 */
internal object TavernRecruit {
    fun observedBonusKeywords(card: CardRuleDefinition?, entity: EntitySnapshot): Map<String, String> = buildMap {
        for ((name, id) in ResolutionQuery.bonusKeywordTagIds) {
            val printed = card?.baseTags?.get(name)
            val observed = entity.tags[name] ?: entity.tags[id]
            val value = observed ?: printed?.let { if (entity.isSilenced) "0" else it }
            if (value != null) put(name, value)
        }
    }

    fun observedScriptStats(card: CardRuleDefinition?, tags: Map<String, String>): Map<String, String> = buildMap {
        if (card == null) return@buildMap
        val printed = card.cardId.removeSuffix("_G") in TavernTrade.printedParameters
        for ((index, id) in CardScriptData.tagIds.withIndex()) {
            val name = "TAG_SCRIPT_DATA_NUM_${index + 1}"
            val value = card.baseTags[name] ?: continue
            (tags[id] ?: value.takeIf { printed })?.let { put(name, it) }
        }
    }

    fun import(snapshot: GameSnapshot, rules: RuleSet): RecruitState {
        val player = snapshot.currentPlayerId ?: throw RequiredInformation("currentPlayerId", "招募快照缺少当前玩家")
        val view = snapshot.battlegrounds(player)
        val trinkets = TavernTrinkets.offer(snapshot, player)
        val timewarp = TavernTimewarp.offer(snapshot, player)
        if (timewarp == null && view.recruitTurn == 1 && !LegalActions.hasCurrentOptions(snapshot) && snapshot.entities.values.any {
                it.controllerId == player && it.zone == ZoneEnum.PLAY &&
                    rules.find(it.cardId)?.baseTags?.get("BACON_FIRST_TURN_TIMEWARP") == "1"
            }) throw RequiredInformation("tavern:timewarp:first", "需要伊特努丝首回合的大型时空扭曲选项或下一回合快照")
        if (view.isTimewarpInProgress && timewarp == null)
            throw RequiredInformation("tavern:timewarp:offer", "需要时空扭曲酒馆的当前选择或返回招募后的快照")
        val hasOffer = trinkets != null || timewarp != null
        if (view.phase != BattlegroundsView.PhaseEnum.RECRUIT || snapshot.step != "MAIN_ACTION" && !hasOffer) {
            throw UnsupportedMechanic("当前酒馆阶段无法执行招募动作：${view.phase}")
        }
        if (snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED || !hasOffer && !LegalActions.hasCurrentOptions(snapshot)) {
            throw RequiredInformation("tavern:options", "需要当前招募阶段已同步的客户端选项")
        }
        if (!hasOffer && LegalActions.hasBlockingChoice(snapshot, player))
            throw RequiredInformation("tavern:choice", "需要当前招募选择结算后的快照")
        val shopkeeper = view.bartender?.playerId ?: throw RequiredInformation("tavern:shopkeeper", "需要酒保玩家编号")
        if (player == shopkeeper || snapshot.player(player).entity == null)
            throw UnsupportedMechanic("招募玩家必须与酒保分别对应有效的玩家实体")
        val options = snapshot.options.options.filter { it.type == "POWER" }.groupBy { it.entityId }
        val choiceDisplays = options.flatMap { (id, sourceOptions) ->
            val source = id?.let(snapshot.entities::get)
            if (source?.isChooseOne != true || source.controllerId != player || source.zone != ZoneEnum.HAND)
                emptyList()
            else sourceOptions.flatMap { it.subOptions }.mapNotNull { it.entityId }.filter { branch ->
                snapshot.entities[branch]?.zone == ZoneEnum.SETASIDE
            }
        }.toSet()
        val heroPowers = snapshot.entities.values.filter { entity ->
            entity.controllerId == player && entity.zone == ZoneEnum.PLAY && entity.cardType == CardTypeEnum.HERO_POWER &&
                    options[entity.id].orEmpty().any {
                        it.subOptions.isEmpty() && it.error in setOf("NONE", "REQ_ENOUGH_MANA", "REQ_TARGET_TO_PLAY")
                    } && rules.find(entity.cardId)?.let { rule ->
                        rule.unsupportedFeatures.isEmpty() && rule.abilities.any { it.kind == AbilityKindEnum.ACTIVATED }
                    } == true
        }.map { it.id }.toSet()
        val available = LegalActions.available(snapshot, player)
        val usedActivations = view.minions.filter { entity ->
            rules.find(entity.cardId)?.baseTags?.containsKey("INTERACTABLE_OBJECT_COST") == true &&
                    options[entity.id].orEmpty().none {
                        it.error in setOf("NONE", "REQ_ENOUGH_MANA", "REQ_TARGET_TO_PLAY") &&
                                BattlegroundsActions.isMinionActivationOption(snapshot, it)
                    }
        }.mapTo(mutableSetOf()) { SimEntityRef.Observed(it.id) }
        val choiceBranches = options.mapNotNull { (id, sourceOptions) ->
            val source = id?.let(snapshot.entities::get) ?: return@mapNotNull null
            val rule = rules.find(source.cardId) ?: return@mapNotNull null
            val choose = rule.abilities.flatMap { it.program.effects }.filterIsInstance<Effect.Choose>().singleOrNull()
                ?: return@mapNotNull null
            if (rule.unsupportedFeatures.isNotEmpty() || rule.abilities.any { it.targets.isNotEmpty() }) return@mapNotNull null
            val option = sourceOptions.singleOrNull { it.error == "NONE" && it.subOptions.size == choose.options.size }
                ?: return@mapNotNull null
            if (option.subOptions.map { it.index } != choose.options.indices.toList()) return@mapNotNull null
            val ids = option.subOptions.mapNotNull { it.entityId }
            if (ids.size != choose.options.size || ids.distinct().size != ids.size || ids.any { it !in snapshot.entities })
                return@mapNotNull null
            val authorized = available.filterIsInstance<GameAction.PlayCard>()
                .filter { it.entityId == source.id && it.targetEntityIds.isEmpty() && it.magneticTargetEntityId == null }
                .mapNotNull { it.choiceEntityId }.toSet()
            val allowed = option.subOptions.filter { it.error == "NONE" && it.targets.isEmpty() &&
                    (it.powerKeyword == null || it.powerKeyword == 0) && it.entityId in authorized }
                .associate { requireNotNull(it.entityId) to it.index }
            if (allowed.isEmpty()) return@mapNotNull null
            source.id to allowed
        }.toMap()
        val actions = buildList {
            for (action in available) {
                when (action) {
                    is GameAction.PlayCard -> {
                        val source = snapshot.entities.getValue(action.entityId)
                        val rule = rules.find(source.cardId) ?: continue
                        if (rule.abilities.any { ability -> ability.program.effects.any { it is Effect.Choose } } &&
                            action.choiceEntityId == null) continue
                        if ((action.choiceEntityId != null && action.choiceEntityId !in choiceBranches[source.id].orEmpty()) ||
                            rule.unsupportedFeatures.isNotEmpty() || source.zone != ZoneEnum.HAND ||
                            source.cardType !in setOf(CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL)) continue
                        if (source.cardType == CardTypeEnum.MINION) {
                            if (action.magneticTargetEntityId != null) {
                                add(action)
                                continue
                            }
                            val size = view.minions.size
                            if (size >= 7) continue
                            val merged = available.filterIsInstance<GameAction.PlayCard>()
                                .filter { it.entityId == source.id && it.magneticTargetEntityId != null }.map { it.position }
                            for (position in 0..size) if (position !in merged)
                                add(GameAction.PlayCard(source.id, action.targetEntityIds, position, action.choiceEntityId))
                        } else add(action)
                    }
                    is GameAction.UsePower -> if (action.abilityEntityId == null &&
                        (action.entityId in heroPowers || snapshot.entities[action.entityId]?.cardType == CardTypeEnum.MINION))
                        add(action)
                    is GameAction.MoveMinion -> add(action)
                    else -> if (TavernShop.supports(action)) add(action)
                }
            }
        }
        val shop = view.shop.associateBy { it.id }
        val buyButtons = mutableMapOf<Int, Int>()
        val shopButtons = mutableSetOf<Int>()
        for (button in snapshot.entities.values) {
            if (button.controllerId != player || button.zone != ZoneEnum.PLAY) continue
            val kind = BattlegroundsActions.buttonKind(button.cardId) ?: continue
            val powers = options[button.id].orEmpty()
            val usable = powers.filter { it.subOptions.isEmpty() && (it.error in setOf("NONE", "REQ_ENOUGH_MANA") ||
                kind == BattlegroundsActions.ButtonKindEnum.SELL && it.error == "REQ_TARGET_TO_PLAY" ||
                kind in buyButtonKinds && it.error == "REQ_HAND_NOT_FULL") }
            if (kind in buyButtonKinds) {
                if (powers.isNotEmpty() && usable.isEmpty()) continue
                val linked = button.intTag("2442").takeIf { it in shop }
                val validTargets = usable.flatMap { it.targets }.filter { it.error == "NONE" && it.entityId in shop }
                    .mapNotNull { it.entityId }.distinct()
                val item = linked ?: validTargets.singleOrNull() ?: continue
                if (linked != null && usable.any { option -> option.targets.any { it.entityId == item && it.error != "NONE" } }) continue
                val type = if (kind == BattlegroundsActions.ButtonKindEnum.BUY_MINION) CardTypeEnum.MINION else CardTypeEnum.BATTLEGROUND_SPELL
                if (shop[item]?.cardType == type) buyButtons[item] = button.id
            } else if (usable.isNotEmpty()) shopButtons += button.id
        }
        val blockedHandCards = view.hand.filter { entity ->
            entity.id !in choiceBranches && options[entity.id].orEmpty().none {
                it.subOptions.isEmpty() && it.error in setOf("NONE", "REQ_NUM_MINION_SLOTS", "REQ_TARGET_TO_PLAY")
            }
        }.map { it.id }.toSet()
        val tripleRewards = view.hand.filter { it.cardType == CardTypeEnum.MINION &&
                (it.intTag("BACON_TRIPLED_BASE_MINION_ID") > 0 ||
                        rules.find(it.cardId)?.baseTags?.containsKey("BACON_TRIPLED_BASE_MINION_ID") == true)
        }.associate { SimEntityRef.Observed(it.id) as SimEntityRef to FlagStateEnum.UNKNOWN }
        val fullHand = view.hand.size >= (snapshot.player(player).entity?.intTag("MAXHANDSIZE")?.takeIf { it > 0 } ?: 10)
        val unknownSpellcraft = fullHand && snapshot.entities.values.any {
            it.controllerId == player && it.cardType == CardTypeEnum.MINION && it.zone !in setOf(ZoneEnum.HAND, ZoneEnum.DECK) &&
                    TavernSpellcraft.spell(rules.find(it.cardId)) != null
        }
        val nextGold = snapshot.entities.values.count { TavernShop.importsGoldTracker(it, snapshot, player) }
        return RecruitState(player, shopkeeper, snapshot.entities.keys.max(), actions, buyButtons, shopButtons,
            blockedHandCards, tripleRewards = tripleRewards, trinketOffer = trinkets, heroPowers = heroPowers,
            choiceBranches = choiceBranches, choiceDisplays = choiceDisplays,
            pendingSpellcraft = if (unknownSpellcraft) null else emptyList(),
            pendingGold = if (nextGold == 0) emptyMap() else mapOf(1 to nextGold),
            shopBuffs = TavernShopBonuses.imported(snapshot, player), timewarpOffer = timewarp,
            usedMinionActivations = usedActivations)
    }

    private val buyButtonKinds = setOf(BattlegroundsActions.ButtonKindEnum.BUY_MINION, BattlegroundsActions.ButtonKindEnum.BUY_SPELL)

    fun count(work: ResolutionState, player: SimEntityRef, tag: String) {
        val value = work.entity(player).number(tag) ?: 0
        work.set(player, tag, Math.incrementExact(value))
    }

    fun knownPowerUses(power: SimEntity): Int? = power.number("HEROPOWER_ACTIVATIONS_THIS_TURN") ?: power.number("406")

    fun refreshActivation(work: ResolutionState, ref: SimEntityRef) {
        val recruit = work.recruit ?: return
        if (ref in recruit.usedMinionActivations)
            work.recruit = recruit.copy(usedMinionActivations = recruit.usedMinionActivations - ref)
    }

    fun activationCost(minion: SimEntity, rule: CardRuleDefinition?): Int? =
        (minion.tags["INTERACTABLE_OBJECT_COST"] ?: minion.tags["4090"] ?: rule?.baseTags?.get("INTERACTABLE_OBJECT_COST"))
            ?.toIntOrNull()?.takeIf { it >= 0 }

    fun participants(snapshot: GameSnapshot, recruit: RecruitState): List<EntitySnapshot> =
        snapshot.entities.values.filter { entity ->
            entity.cardType == CardTypeEnum.GAME ||
                    TavernTimewarp.displays(recruit.timewarpOffer, entity.id) ||
                    entity.id in recruit.choiceDisplays && entity.zone == ZoneEnum.SETASIDE ||
                    entity.cardType == CardTypeEnum.PLAYER && entity.intTag("PLAYER_ID") in setOf(recruit.playerId, recruit.shopkeeperId) ||
                    entity.controllerId == recruit.playerId ||
                    entity.controllerId == recruit.shopkeeperId && entity.zone == ZoneEnum.PLAY &&
                    (entity.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.BATTLEGROUND_SPELL) ||
                        entity.cardType == CardTypeEnum.ENCHANTMENT && snapshot.entities[entity.attachedEntityId]?.let {
                            it.controllerId == recruit.shopkeeperId && it.zone == ZoneEnum.PLAY && it.cardType == CardTypeEnum.MINION
                        } == true)
        }

    fun candidates(state: SimulationState, rules: RuleSet, skipUnsupported: Boolean): List<GameAction> {
        val recruit = requireNotNull(state.recruit)
        recruit.timewarpOffer?.let { return TavernTimewarp.candidates(state, it) }
        recruit.trinketOffer?.takeIf { it.status == ChoiceStatusEnum.OFFERED }?.let {
            return TavernTrinkets.candidates(state, it, rules)
        }
        if (state.step != "MAIN_ACTION" || state.currentPlayerId != recruit.playerId) return emptyList()
        val shop = TavernShop.candidates(state, recruit, rules).filter { action ->
            action !is GameAction.Buy || skipUnsupported ||
                    rules.find(state.entity(recruit.reference(action.entityId))?.cardId)?.unsupportedFeatures?.isEmpty() == true
        }
        val player = state.player(recruit.playerId)
        val selections = ActionCandidates(state, rules, skipUnsupported)
        val powers = mutableListOf<GameAction.UsePower>()
        for (entity in state.entities.values) {
            if (entity.zone != "PLAY" || entity.controllerId != recruit.playerId ||
                entity.abilities.none { it.enabled && it.definition.kind == AbilityKindEnum.ACTIVATED }) continue
            val id = recruit.actionId(entity.ref)
            val rule = rules.find(entity.cardId) ?: continue
            if (rule.unsupportedFeatures.isNotEmpty()) continue
            val cost = when (entity.tags["CARDTYPE"]) {
                "MINION" -> {
                    if (entity.ref in recruit.usedMinionActivations || entity.number("SILENCED") == 1) continue
                    activationCost(entity, rule) ?: continue
                }
                "HERO_POWER" -> {
                    if (id !in recruit.heroPowers || (entity.number("EXHAUSTED") ?: 0) > 0) continue
                    if (player == null || !TavernPower.available(entity, player, rule.baseTags)) continue
                    if (rule.baseTags["TAVERN_POWER_ONCE_PER_GAME"] == "1" &&
                        state.entities.values.count { it.zone == "PLAY" && it.controllerId == recruit.playerId &&
                                it.tags["CARDTYPE"] == "MINION" } >= 7) continue
                    val limit = rule.baseTags["HERO_POWER_USES_PER_TURN"]?.toInt()
                    if (limit != null && (knownPowerUses(entity) ?: 0) >= limit) continue
                    entity.number("COST") ?: continue
                }
                else -> continue
            }
            if (player == null || cost < 0 || cost > TavernShop.gold(player)) continue
            val specs = entity.targetSpecs(setOf(AbilityKindEnum.ACTIVATED))
            if (specs.size > 1 || specs.any { it.maxCount > 1 }) continue
            try {
                for (selection in selections.selections(entity, specs)) {
                    val target = selection.targets.values.singleOrNull()?.singleOrNull()
                    powers += GameAction.UsePower(id, target?.let(recruit::actionId))
                }
            } catch (missing: RequiredInformation) {
                if (!skipUnsupported) throw missing
            } catch (unsupported: UnsupportedMechanic) {
                if (!skipUnsupported) throw unsupported
            }
        }
        recruit.actions?.let { initial -> return initial.filter {
            when {
                it is GameAction.PlayCard -> try {
                    state.entity(recruit.reference(it.entityId))?.let { card -> SecretZone.canPlay(card, state, rules) } == true
                } catch (missing: RequiredInformation) {
                    if (!skipUnsupported) throw missing
                    false
                }
                it is GameAction.UsePower -> it in powers
                TavernShop.supports(it) -> it in shop
                else -> true
            }
        } }
        val result = mutableListOf<GameAction>()
        val owned = state.entities.values.filter { it.controllerId == recruit.playerId }
        val board = owned.filter { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" }
        for (entity in owned) {
            if (entity.zone != "HAND" || entity.tags["CARDTYPE"] !in setOf("SPELL", "BATTLEGROUND_SPELL", "MINION")) continue
            val id = recruit.actionId(entity.ref)
            val rule = rules.find(entity.cardId) ?: continue
            if (id in recruit.blockedHandCards && entity.number("BACON_TIMEWARP_UNLOCKED") != 1 ||
                rule.baseTags["LITERALLY_UNPLAYABLE"] == "1" || rule.unsupportedFeatures.isNotEmpty()) continue
            if (rule.abilities.any { ability -> ability.program.effects.any { it is Effect.Choose } } &&
                id !in recruit.choiceBranches && entity.ref !is SimEntityRef.Generated) continue
            val isMinion = entity.tags["CARDTYPE"] == "MINION"
            try {
                val magnetic = if (isMinion) MagneticPlay.targets(state, entity, rule) else emptyMap()
                if (isMinion && board.size >= 7 && magnetic.isEmpty()) continue
                if (!SecretZone.canPlay(entity, state, rules)) continue
                val specs = entity.targetSpecs(playAbilityKinds(entity, player, state.entities.values))
                if (specs.size > 1 && specs.any { it.minCount != 1 || it.maxCount != 1 }) continue
                for (selection in selections.selections(entity, specs)) {
                    val targets = specs.flatMap { selection.targets[it.key].orEmpty() }.map(recruit::actionId)
                    val branches = recruit.choiceBranches[id]?.keys?.map { it as Int? } ?: listOf(null)
                    for (branch in branches) {
                        if (isMinion) for (position in 0..board.size) {
                            val mech = magnetic[position]
                            if (mech != null && targets.isEmpty() && branch == null)
                                result += GameAction.PlayCard(id, emptyList(), position, null, recruit.actionId(mech))
                            else if (mech == null && board.size < 7) result += GameAction.PlayCard(id, targets, position, branch)
                        }
                        else result += GameAction.PlayCard(id, targets, null, branch)
                    }
                }
            } catch (missing: RequiredInformation) {
                if (!skipUnsupported) throw missing
            } catch (unsupported: UnsupportedMechanic) {
                if (!skipUnsupported) throw unsupported
            }
        }
        val canMove = state.entities.values.any { it.tags["CARDTYPE"] == "GAME" && it.tags["ALLOW_MOVE_MINION"] == "1" }
        if (canMove) for (entity in board) {
            for (position in board.indices) if (position + 1 != entity.position)
                result += GameAction.MoveMinion(recruit.actionId(entity.ref), position)
        }
        return result + powers + shop
    }

    fun authorized(action: GameAction, actions: List<GameAction>): Boolean {
        if (action in actions) return true
        return action is GameAction.PlayCard && action.position == null &&
                action.magneticTargetEntityId == null && actions.any {
                    it is GameAction.PlayCard && it.magneticTargetEntityId == null && it.entityId == action.entityId && it.targetEntityIds == action.targetEntityIds &&
                            it.choiceEntityId == action.choiceEntityId
                }
    }

    fun move(work: ResolutionState, action: GameAction.MoveMinion, recruit: RecruitState) {
        val board = work.zone(recruit.playerId, "PLAY").filter { it.tags["CARDTYPE"] == "MINION" }
            .sortedBy { it.position }.toMutableList()
        if (board.map { it.position } != (1..board.size).toList() || action.position !in board.indices)
            throw UnsupportedMechanic("移动随从需要当前阵容的完整站位")
        val ref = recruit.reference(action.entityId)
        val source = board.singleOrNull { it.ref == ref } ?: throw UnsupportedMechanic("移动来源不在己方阵容")
        board.remove(source)
        board.add(action.position, source)
        board.forEachIndexed { index, entity -> work.set(entity.ref, "ZONE_POSITION", index + 1) }
    }
}
