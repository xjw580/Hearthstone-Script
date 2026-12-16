package club.xiaojiawei.hs.api

/**
 * 根据完整客户端选项包进行基础动作映射，不预测卡牌效果或界面几何位置。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object LegalActions {
    /**
     * 判断客户端选项是否与当前快照匹配且可用。
     */
    fun hasCurrentOptions(state: GameSnapshot): Boolean {
        val packet = state.options
        val evidence = packet.version
        val current = state.version
        return packet.availability == OptionsSnapshot.AvailabilityEnum.AVAILABLE && evidence != null &&
                evidence.sessionId == current.sessionId && evidence.epoch == current.epoch && evidence.revision <= current.revision
    }

    /**
     * 根据当前快照和玩家生成可表达的合法动作。
     */
    fun available(state: GameSnapshot, playerId: PlayerId): List<GameAction> {
        if (!hasCurrentOptions(state) || state.syncStatus != SyncStatusEnum.SYNCHRONIZED || state.currentPlayerId != playerId ||
            state.step != "MAIN_ACTION" || hasBlockingChoice(state, playerId)
        ) return emptyList()
        val result = LinkedHashSet<GameAction>()
        if (state.gameType == "GT_BATTLEGROUNDS" && state.battlegrounds(playerId).phase != BattlegroundsView.PhaseEnum.RECRUIT) return emptyList()
        state.options.options.forEach { option ->
            mapOption(state, playerId, option).forEach { result.addAll(Magnetic.variants(state, playerId, it)) }
        }
        if (state.gameType == "GT_BATTLEGROUNDS") result.addAll(BattlegroundsActions.moves(state, playerId))
        return ApiChecks.immutableList(result)
    }

    /**
     * 当前玩家或公开展示的选择请求尚未完成时，普通行动需等待选择结算。
     */
    fun hasBlockingChoice(state: GameSnapshot, playerId: PlayerId): Boolean = state.choices.values.any {
        it.status == ChoiceStatusEnum.OFFERED && (it.playerId == playerId ||
                it.kind == ChoiceKindEnum.GENERAL && it.metadata.visibility == ChoiceVisibilityEnum.SHOWN)
    }

    /**
     * 调用方须先通过状态和选项包检查，才能授权这些已映射动作。
     */
    internal fun mapOption(state: GameSnapshot, playerId: PlayerId, option: OptionsSnapshot.Option): List<GameAction> {
        val choiceSource = option.entityId?.let(state.entities::get)
        if (choiceSource?.isChooseOne == true && choiceSource.zone == ZoneEnum.HAND && option.subOptions.isNotEmpty()) {
            if (option.type != "POWER" || option.error != "NONE" || !choiceSource.isControlledBy(playerId) ||
                choiceSource.cardId.isBlank() ||
                option.powerKeyword?.let { it != 0 } == true || option.targets.isNotEmpty() ||
                state.options.options.count { it.entityId == choiceSource.id && it.subOptions.isNotEmpty() } != 1 ||
                option.subOptions.map { it.index } != listOf(0, 1) || choiceSource.cardType !in setOf(
                    CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL
                ) || option.subOptions.mapNotNull { it.entityId }.distinct().size != 2
            ) return emptyList()
            return option.subOptions.flatMap { sub ->
                val branch = sub.entityId
                if (sub.error != "NONE" || branch == null || branch !in state.entities ||
                    sub.powerKeyword?.let { it != 0 } == true) emptyList()
                else {
                    val targets = if (sub.targets.isEmpty()) listOf(null) else sub.targets
                        .filter { target ->
                            target.error == "NONE" && target.entityId != choiceSource.id &&
                                    state.entities[target.entityId]?.zone in setOf(ZoneEnum.HAND, ZoneEnum.PLAY)
                        }
                        .map { it.entityId }
                    targets.map { GameAction.PlayCard(choiceSource.id, listOfNotNull(it), null, branch) }
                }
            }
        }
        if (state.gameType == "GT_BATTLEGROUNDS") return BattlegroundsActions.mapOption(state, playerId, option)
        val result = LinkedHashSet<GameAction>()
        if (option.subOptions.isNotEmpty()) {
            val source = state.entities[option.entityId] ?: return emptyList()
            if (option.type != "POWER" || option.error != "NONE" || source.controllerId != playerId ||
                option.powerKeyword?.let { it != 0 } == true
            ) return emptyList()
            return option.subOptions.filter { sub ->
                sub.error == "NONE" && sub.entityId != null &&
                        MinionAbilities.index(state, source.id, sub.entityId) != null
            }.flatMap { sub ->
                if (sub.targets.isEmpty()) listOf(GameAction.UsePower(source.id, null, sub.entityId))
                else sub.targets.filter { it.error == "NONE" && it.entityId in state.entities }
                    .map { GameAction.UsePower(source.id, it.entityId, sub.entityId) }
            }
        }
        if (option.type == "END_TURN") {
            if (option.entityId == null && option.rawEntity.isEmpty() && option.targets.isEmpty() &&
                (option.powerKeyword == null || option.powerKeyword == 0) && option.error in setOf("NONE", "INVALID")
            )
                result.add(GameAction.EndTurn())
            return ApiChecks.immutableList(result)
        }
        if (option.type != "POWER" || option.error != "NONE" || option.entityId == null) return emptyList()
        val source = state.entities[option.entityId] ?: return emptyList()
        if (!source.isControlledBy(playerId)) return emptyList()
        val deckVariants = deckActionVariants(state, source)
        if (option in deckVariants) {
            val deckAction = if (source.isForge) GameAction.Forge(source.id) else GameAction.Trade(source.id)
            val targeted = deckVariants.any { it.targets.isNotEmpty() }
            if (targeted && option.targets.isEmpty()) return listOf(deckAction)
            if (!targeted) {
                if (deckVariants.any { it.error != "NONE" }) return emptyList()
                return listOf(GameAction.PlayCard(source.id, null, null), deckAction)
            }
        } else if (!ordinaryPower(state, option)) return emptyList()
        val zone = source.zone
        val type = source.cardType
        val targets: List<EntityId?> = if (option.targets.isEmpty()) listOf(null) else option.targets
            .filter { it.error == "NONE" && it.entityId != null && state.entities.containsKey(it.entityId) }
            .map { it.entityId }
        for (target in targets) {
            when {
                zone == ZoneEnum.PLAY && source.isLaunchpad && target == null -> result.add(GameAction.UsePower(source.id))
                zone == ZoneEnum.HAND && type in setOf(CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.WEAPON, CardTypeEnum.HERO, CardTypeEnum.LOCATION) ->
                    if (target != source.id) result.add(GameAction.PlayCard(source.id, target, null))

                zone == ZoneEnum.PLAY && type in setOf(CardTypeEnum.HERO_POWER, CardTypeEnum.LOCATION) -> result.add(
                    GameAction.UsePower(
                        source.id,
                        target
                    )
                )

                zone == ZoneEnum.PLAY && combat(source) && target != null -> {
                    val victim = state.entities[target]
                    if (combat(victim) && victim!!.zone == ZoneEnum.PLAY && opposing(victim, playerId))
                        result.add(GameAction.Attack(source.id, target))
                }
            }
        }
        return ApiChecks.immutableList(result)
    }

    /**
     * 已提供关键词的选项使用明确值；缺失关键词时按实体和完整包的唯一动作形状推理。
     * 保留原始 null，不把缺失字段改写成客户端证明的零值。相同来源有多个 POWER
     * （包括被拒绝的变体），或实体具有特殊操作标记时，文本不能区分具体变体。
     */
    internal fun ordinaryPower(state: GameSnapshot, option: OptionsSnapshot.Option): Boolean {
        option.powerKeyword?.let { return it == 0 }
        val source = option.entityId?.let { state.entities[it] } ?: return false
        if (source.cardId.isBlank()) return false
        if (option.targets.isNotEmpty() && deckActionVariants(state, source).any { it.index == option.index }) return true
        val variants = state.options.options.filter { it.type == "POWER" && it.entityId == source.id }
        if (variants.size != 1 || variants.single().index != option.index) return false
        if (SPECIAL_OPERATIONS.any { tag -> source.tags[tag]?.let { it.toInt() != 0 } == true }) return false
        return when (source.zone) {
            ZoneEnum.HAND -> source.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.WEAPON, CardTypeEnum.HERO, CardTypeEnum.LOCATION)
            ZoneEnum.PLAY -> source.cardType in setOf(CardTypeEnum.HERO_POWER, CardTypeEnum.LOCATION, CardTypeEnum.HERO, CardTypeEnum.MINION)
            else -> false
        }
    }

    private val SPECIAL_OPERATIONS = setOf("TRADEABLE", "FORGE", "CHOOSE_ONE", "TITAN", "LAUNCHPAD")

    /**
     * 处理可锻造手牌及已支持交易牌的普通使用和牌库操作；无目标且错误不同的变体仍无法区分。
     */
    private fun deckActionVariants(state: GameSnapshot, source: EntitySnapshot): List<OptionsSnapshot.Option> {
        if (source.zone != ZoneEnum.HAND || source.cardId.isBlank()) return emptyList()
        val tag = when {
            source.isForge && source.cardType in setOf(
                CardTypeEnum.MINION, CardTypeEnum.SPELL, CardTypeEnum.WEAPON, CardTypeEnum.HERO, CardTypeEnum.LOCATION
            ) -> "FORGE"
            source.isTradeable && source.cardId in setOf("DED_004", "SW_412") -> "TRADEABLE"
            else -> return emptyList()
        }
        if (SPECIAL_OPERATIONS.minus(tag).any {
                source.tags[it]?.toIntOrNull()?.let { value -> value != 0 } == true
            }
        ) return emptyList()
        val variants = state.options.options.filter { it.type == "POWER" && it.entityId == source.id }
        return variants.takeIf { it.size == 2 && it.all { row -> row.powerKeyword == null && row.subOptions.isEmpty() } }
            ?: emptyList()
    }

    /**
     * 判断动作是否获得当前快照中客户端选项的授权。
     */
    fun isAuthorized(state: GameSnapshot, playerId: PlayerId, action: GameAction): Boolean {
        var checked = action
        if (action is GameAction.PlayCard) {
            if (action.magneticTargetEntityId != null) return available(state, playerId).contains(action)
            if (action.position != null) {
                val source = state.entities[action.entityId] ?: return false
                if (source.cardType !in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION)) return false
                val size = state.entities.values.count {
                    it.zone == ZoneEnum.PLAY &&
                            it.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION) && it.isControlledBy(playerId)
                }
                if (action.position > size) return false
            }
            // 当前 options 只授权首次指向；后续目标由执行器在对应阶段验证。
            checked = GameAction.PlayCard(action.entityId, listOfNotNull(action.targetEntityIds.firstOrNull()), null, action.choiceEntityId)
        }
        return available(state, playerId).contains(checked)
    }

    private fun combat(entity: EntitySnapshot?): Boolean =
        entity != null && entity.cardType in setOf(CardTypeEnum.HERO, CardTypeEnum.MINION)

    private fun opposing(entity: EntitySnapshot, playerId: PlayerId): Boolean {
        val controller = entity.controllerId
        return controller > 0 && controller != playerId
    }
}
