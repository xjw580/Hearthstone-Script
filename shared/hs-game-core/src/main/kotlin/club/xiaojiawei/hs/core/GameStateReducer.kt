package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.log.EntityReference
import club.xiaojiawei.hs.log.ProtocolEvent
import club.xiaojiawei.hs.log.ProtocolEvent.*
import java.util.*
import java.util.function.BiConsumer
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.Predicate

/**
 * 观测状态由单一写入者重建，插件、驱动和模拟器均不能修改。
 * 重建器属于一个输入会话；CREATE_GAME 推进纪元，确保旧对局的引用
 * 和决策无法复用。未知标签继续保留为原始字符串。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GameStateReducer(sessionId: String) {
    private val sessionId: String
    private var epoch: Long = 0
    private var revision: Long = 0
    private var started = false
    private var desynchronized = false
    private var timelineReset = false
    private var rebuildingTimeline = false
    private var resetPlayers = emptySet<Int>()
    private var resetCompletionTask: Int? = null
    private var ended = false
    private var options: OptionsSnapshot = OptionsSnapshot.unavailable()
    private var gameEntityId: Int? = null
    private var gameType = ""
    private var bartenderPlayer: MutableEntity? = null
    private var bartenderHeroId: Int? = null
    private var bartenderReturnOrder = -1L
    private var confirmedRecruitStep: Long? = null
    private var currentTaskList: Int? = null
    private var cachedSnapshot: GameSnapshot? = null
    private val entities: MutableMap<Int, MutableEntity> = LinkedHashMap<Int, MutableEntity>()
    private val entitySnapshots = LinkedHashMap<Int, EntitySnapshot>()
    private val namedPlayers: MutableMap<String, Int> = LinkedHashMap<String, Int>()
    private val placeholderPlayers: MutableMap<String, MutableSet<Int>> = HashMap<String, MutableSet<Int>>()
    private val choices: MutableMap<ChoiceKey, ChoiceSnapshot> = LinkedHashMap<ChoiceKey, ChoiceSnapshot>()
    private val choiceVisibilityOrders: MutableMap<ChoiceKey, Long> = HashMap<ChoiceKey, Long>()
    private val previousTimelineDisplays = mutableSetOf<Int>()
    private val ambiguousChoiceDisplays: MutableSet<ChoiceKey> = HashSet<ChoiceKey>()
    private val blocks: Deque<BlockStarted> = ArrayDeque<BlockStarted>()
    private val pendingTaskLists: MutableSet<Int> = HashSet<Int>()
    private val completedTaskLists: MutableMap<Int, Long> = HashMap<Int, Long>()
    private val pending: MutableList<Pending> = ArrayList<Pending>()
    private val diagnostics: MutableList<StateDiagnostic> = ArrayList<StateDiagnostic>()

    init {
        StateVersion(sessionId, 0, 0)
        this.sessionId = sessionId
    }

    /** 所有访问共用同一个同步边界，包括快照复制。  */
    @Synchronized
    fun apply(event: ProtocolEvent): GameSnapshot {
        if (event is ActionResponse) return snapshot()
        if (event is GameCreated) {
            clearState()
            currentTaskList = event.taskList
            epoch++
            started = true
        }
        revision++
        try {
            if (!applyEvent(event, revision)) {
                if (pending.size >= MAX_PENDING) fail("PENDING_LIMIT", "Unresolved entity/choice limit exceeded")
                else pending.add(Pending(event, revision))
            }
            resolvePending()
        } catch (ex: IllegalArgumentException) {
            fail("INVALID_STATE_EVENT", ex.message)
        }
        return snapshot()
    }

    private fun applyEvent(event: ProtocolEvent, order: Long): Boolean {
        when (val e = event) {
            is GameCreated, is ActionResponse -> {}
            is GameTypeObserved -> {
                gameType = e.gameType
                if (gameType == "GT_BATTLEGROUNDS" && started && !desynchronized && !rebuildingTimeline)
                    entities.values.filter { playerId(it) != null }.forEach { it.tagIfAbsent(GameTags.TAVERN_HERO_DAMAGE_TAKEN.name, "0") }
            }
            is DamageObserved -> {
                if (gameType != "GT_BATTLEGROUNDS" || e.amount == 0 || !started || desynchronized) return true
                val id = resolve(e.target) ?: return false
                val hero = entities[id] ?: return false
                if (hero.tags["CARDTYPE"] != "HERO") return true
                val owner = entities.values.singleOrNull { playerId(it) != null && it.tags["HERO_ENTITY"]?.toIntOrNull() == id } ?: return true
                val tag = GameTags.TAVERN_HERO_DAMAGE_TAKEN.name
                val total = owner.tags[tag]?.toInt() ?: return true
                owner.tag(tag, Math.addExact(total, e.amount).toString(), order)
            }
            is TaskListStarted -> currentTaskList = e.taskList
            is TimelineResetObserved -> {
                if (!timelineReset) {
                    epoch++
                    clearBartender()
                    timelineReset = true
                    options = OptionsSnapshot.unavailable()
                    // GameState 已回溯时，ChoiceCardMgr 仍可能在等旧任务结束后才展示、隐藏选择框。
                    previousTimelineDisplays.clear()
                    for (choice in choices.values) {
                        val visibility = choice.metadata.visibility
                        if (visibility == ChoiceVisibilityEnum.WAITING || visibility == ChoiceVisibilityEnum.SHOWN) {
                            previousTimelineDisplays.add(choice.id)
                        }
                    }
                    choices.clear()
                    choiceVisibilityOrders.clear()
                    ambiguousChoiceDisplays.clear()
                    pendingTaskLists.clear()
                    completedTaskLists.clear()
                    pending.clear()
                }
                if (e.authoritative && e.marker == ResetMarkerEnum.GAME_RESET_BLOCK) blocks.clear()
                if (e.authoritative && e.marker == ResetMarkerEnum.RESET_GAME &&
                    blocks.size == 1 && blocks.peek().type == "GAME_RESET" && !rebuildingTimeline
                ) {
                    resetPlayers = entities.values.mapNotNull(::playerId).toSet()
                    // RESET_GAME 的完整实体列表不重发 GameEntity；其他旧实体全部失效。
                    entities.keys.retainAll(setOfNotNull(gameEntityId))
                    entitySnapshots.keys.retainAll(entities.keys)
                    pending.removeAll { it.event !is ChoicesOffered && it.event !is ChoiceVisibilityChanged }
                    rebuildingTimeline = true
                    ended = false
                }
            }

            is OptionsStarted -> {
                options = OptionsSnapshot(
                    OptionsSnapshot.AvailabilityEnum.PENDING,
                    e.packetId, null, java.util.List.of<OptionsSnapshot.Option>()
                )
            }

            is OptionsOffered -> {
                options = OptionsSnapshot(
                    OptionsSnapshot.AvailabilityEnum.AVAILABLE,
                    e.packetId,
                    StateVersion(sessionId, epoch, order),
                    e.options.stream().map<OptionsSnapshot.Option>(Function { option: ProtocolEvent.Option? ->
                        Companion.option(option!!)
                    }).toList()
                )
            }

            is OptionsInvalidated -> {
                // 酒馆同一招募期会接收其他玩家的大厅广播，客户端仍继续使用原选项包。
                // 本地发送、新选择和包本身失效依旧结束它的生命周期；战斗期另由阶段阻止决策。
                if (gameType != "GT_BATTLEGROUNDS" || e.cause != OptionsInvalidated.CauseEnum.UPSTREAM_STATE_ADVANCED)
                    invalidateOptions()
            }
            is OptionSent -> invalidateOptions()
            is EntityUpsert -> {
                val entity = entity(e.entityId)
                if (started && !desynchronized && (e.kind == EntityKindEnum.PLAYER ||
                        rebuildingTimeline && e.tags["CARDTYPE"] == "PLAYER") && entity.tags["CARDTYPE"] != "PLAYER") {
                    // 完整开局的首次玩家包省略初始零资源；不登记标签顺序，延迟的真实变更仍可覆盖初值。
                    for (tag in listOf("RESOURCES", "RESOURCES_USED", "TEMP_RESOURCES")) {
                        entity.tagIfAbsent(tag, "0")
                    }
                    if (gameType == "GT_BATTLEGROUNDS" && !rebuildingTimeline)
                        entity.tagIfAbsent(GameTags.TAVERN_HERO_DAMAGE_TAKEN.name, "0")
                }
                e.cardId?.let { entity.identity(if (it.isEmpty()) null else it, order) }
                e.name?.takeIf { it.isNotEmpty() }?.let { entity.name = it }
                if (e.kind == ProtocolEvent.EntityKindEnum.GAME) {
                    gameEntityId = e.entityId
                    entity.name = "GameEntity"
                    entity.tag("CARDTYPE", "GAME", order)
                }
                if (e.kind == ProtocolEvent.EntityKindEnum.PLAYER) entity.tag("CARDTYPE", "PLAYER", order)
                if (e.playerId != null) {
                    entity.tag("PLAYER_ID", e.playerId.toString(), order)
                    namedPlayers.forEach(BiConsumer { name: String, playerId: Int? ->
                        if (playerId == e.playerId) entity.name = name
                    })
                }
                e.tags.forEach { (tag, value) -> entity.tag(tag, value, order) }
                if (bartenderPlayer == null && e.kind == EntityKindEnum.PLAYER && e.tags["BACON_DUMMY_PLAYER"] == "1") {
                    bartenderPlayer = entity
                    bartenderHeroId = e.tags["HERO_ENTITY"]?.toIntOrNull()
                }
                // 描述符是客户端缓存的实体摘要，不能撤销先前的区域、位置或归属变更。
                // 不登记权威顺序，使延迟解析的真实标签仍能覆盖此补全值。
                if (!rebuildingTimeline) e.descriptorTags.forEach { (tag, value) -> entity.tagIfAbsent(tag, value) }
                observeTerminal(entity)
            }

            is TagChanged -> {
                val heroPlayer = bindBattlegroundsHeroOwner(e)
                var id = heroPlayer ?: resolve(e.entity)
                if (id == null && PLAYER_TAGS.contains(e.tag) && bindOnlyUnnamedPlayer(
                        e.entity.name
                    ) != null
                ) id = resolve(e.entity)
                if (id == null) return false
                val entity = entity(id)
                if (entity === bartenderPlayer && e.tag == "HERO_ENTITY" && e.value.toIntOrNull() == bartenderHeroId &&
                    entity.tags["HERO_ENTITY"] != e.value && order > (entity.orders["HERO_ENTITY"] ?: -1)
                ) bartenderReturnOrder = order
                entity.tag(e.tag, e.value, order)
                observeTerminal(entity)
            }

            is EntityHidden -> {
                val id = resolve(e.entity)
                if (id == null) return false
                val entity = entity(id)
                // 可见卡牌身份变为未知；保留的推断信息应属于独立推断模型，
                // 不能继续留在观测身份字段中。
                entity.identity(null, order)
                e.zone?.takeIf { it.isNotBlank() }?.let { entity.tag("ZONE", it, order) }
            }

            is PlayerNamed -> {
                require(!(e.playerId <= 0 || e.playerName.isBlank())) { "Invalid player identity" }
                if (isPlaceholderName(e.playerName)) {
                    placeholderPlayers.computeIfAbsent(e.playerName, Function { ignored: String? -> HashSet<Int>() })
                        .add(e.playerId)
                    return true
                }
                val previousPlayer = namedPlayers.get(e.playerName)
                require(!(previousPlayer != null && previousPlayer != e.playerId)) { "Player name maps to conflicting player ids" }
                namedPlayers.put(e.playerName, e.playerId)
                entities.values.stream()
                    .filter(Predicate { x: MutableEntity? -> Companion.playerId(x!!) == e.playerId })
                    .forEach(Consumer { x: MutableEntity? -> x!!.name = e.playerName })
            }

            is BlockStarted -> blocks.push(e)
            is BlockEnded -> {
                if (blocks.isEmpty()) fail("UNMATCHED_BLOCK_END", "BLOCK_END without an open block")
                else if (blocks.pop().type == "GAME_RESET" && rebuildingTimeline) {
                    val players = entities.values.filter { playerId(it) != null }
                    val complete = resetPlayers.size >= 2 && players.mapNotNull(::playerId).toSet() == resetPlayers &&
                        players.all { player ->
                            player.tags["HERO_ENTITY"]?.toIntOrNull()?.let { entities[it]?.tags?.get("CARDTYPE") == "HERO" } == true
                        } && gameEntityId != null
                    rebuildingTimeline = false
                    if (complete) {
                        resetCompletionTask = currentTaskList
                        if (resetCompletionTask == null) timelineReset = false
                    }
                    else fail("INCOMPLETE_TIMELINE_RESET", "Reset block did not restore the players and heroes")
                }
            }

            is ChoicesOffered -> {
                invalidateOptions()
                var playerId = resolvePlayer(e.playerName)
                if (playerId == null) playerId = bindOnlyUnnamedPlayer(e.playerName)
                if (playerId == null) return false
                val source = e.source
                val absentSource = source == null || source.entityId == 0
                val sourceId = if (absentSource) null else resolve(source)
                if (!absentSource && sourceId == null) return false
                val metadata = ChoiceMetadata(
                    e.choiceType, source?.raw,
                    e.taskList, ChoiceVisibilityEnum.UNKNOWN
                )
                val offered = ChoiceSnapshot(
                    e.choiceId, playerId, sourceId,
                    e.entityIds, java.util.List.of<Int>(), e.minChoices, e.maxChoices, ChoiceStatusEnum.OFFERED, metadata
                )
                val previous = choices.get(offered.key)
                if (previous != null && (previous.status != ChoiceStatusEnum.COMPLETED ||
                        previous.metadata.visibility != ChoiceVisibilityEnum.HIDDEN || sameOffer(previous, offered))) {
                    require(sameOffer(previous, offered)) { "Choice id reused with different offer context" }
                    return true // 重复提供候选不能重新开启已完成或已隐藏的选择。
                }
                choiceVisibilityOrders.remove(offered.key)
                ambiguousChoiceDisplays.remove(offered.key)
                choices.put(offered.key, offered)
                val task = e.taskList
                if (task != null && completedTaskLists.getOrDefault(task, -1L) < order) {
                    pendingTaskLists.add(task)
                } else {
                    previousTimelineDisplays.remove(e.choiceId)
                }
            }

            is EntitiesChosen -> {
                var playerId = resolvePlayer(e.playerName)
                if (playerId == null) playerId = bindOnlyUnnamedPlayer(e.playerName)
                val offered = if (playerId == null) null else choices.get(ChoiceKey(playerId, e.choiceId))
                if (offered == null || playerId == null) return false
                require(offered.playerId == playerId) { "Choice owner changed" }
                choices.put(
                    offered.key, ChoiceSnapshot(
                        offered.id,
                        offered.playerId,
                        offered.sourceEntityId,
                        offered.offeredEntityIds,
                        e.entityIds,
                        offered.minChoices,
                        offered.maxChoices,
                        ChoiceStatusEnum.COMPLETED,
                        offered.metadata
                    )
                )
            }

            is ChoiceVisibilityChanged -> {
                // 新选择可复用旧编号。带任务号的 WAIT 属于新展示，任务结束前无任务号的回调仍属于旧展示。
                if (e.taskList == null && e.choiceId in previousTimelineDisplays) {
                    if (e.visibility == ChoiceDisplayEnum.HIDDEN) previousTimelineDisplays.remove(e.choiceId)
                    return true
                }
                val candidates = displayChoices(e)
                if (candidates.isEmpty()) return false
                if (candidates.size > 1) {
                    for (candidate in candidates) {
                        if (candidate.metadata!!.visibility == ChoiceVisibilityEnum.HIDDEN) continue
                        ambiguousChoiceDisplays.add(candidate.key)
                        choiceVisibilityOrders.put(candidate.key, order)
                        choices.put(candidate.key, withVisibility(candidate, ChoiceVisibilityEnum.WAITING))
                    }
                    diagnostics.add(
                        StateDiagnostic(
                            "AMBIGUOUS_CHOICE_DISPLAY",
                            "Display record for choice " + e.choiceId + " lacks a unique player/task context"
                        )
                    )
                    return true
                }
                val offered: ChoiceSnapshot = candidates.first()
                require(!(e.taskList != null && e.taskList != offered.metadata!!.taskList)) { "Choice display task list does not match its offer" }
                if (order < choiceVisibilityOrders.getOrDefault(offered.key, -1L)!!) return true
                val visibility = when (e.visibility) {
                    ChoiceDisplayEnum.WAITING, ChoiceDisplayEnum.HIDING -> ChoiceVisibilityEnum.WAITING
                    ChoiceDisplayEnum.SHOWN -> ChoiceVisibilityEnum.SHOWN
                    ChoiceDisplayEnum.HIDDEN -> ChoiceVisibilityEnum.HIDDEN
                }
                // 迟到的重复 BEGIN/WAIT 不能重新开启已经结束的展示。
                if (offered.metadata!!.visibility == ChoiceVisibilityEnum.HIDDEN) return true
                ambiguousChoiceDisplays.remove(offered.key)
                choiceVisibilityOrders.put(offered.key, order)
                choices.put(offered.key, withVisibility(offered, visibility))
            }

            is TaskListEnded -> {
                if (currentTaskList == e.taskList) currentTaskList = null
                if (pendingTaskLists.remove(e.taskList) && previousTimelineDisplays.isNotEmpty()) {
                    for (choice in choices.values) {
                        if (choice.metadata.taskList == e.taskList) previousTimelineDisplays.remove(choice.id)
                    }
                }
                completedTaskLists.put(e.taskList, order)
                if (resetCompletionTask == e.taskList) {
                    resetCompletionTask = null
                    timelineReset = false
                }
            }
        }
        return true
    }

    private fun displayChoices(display: ChoiceVisibilityChanged): MutableList<ChoiceSnapshot> {
        val sameId: MutableList<ChoiceSnapshot> =
            choices.values.stream().filter(Predicate { c: ChoiceSnapshot? -> c!!.id == display.choiceId }).toList()
        if (display.taskList != null) {
            val exact: MutableList<ChoiceSnapshot> =
                sameId.stream().filter(Predicate { c: ChoiceSnapshot -> c.metadata!!.taskList == display.taskList })
                    .toList()
            val awaitingOffer = pending.stream().anyMatch(Predicate { p: Pending? ->
                p!!.event is ChoicesOffered
                        && (p.event as ChoicesOffered).choiceId == display.choiceId && (p.event as ChoicesOffered).taskList == display.taskList
            })
            require(!(exact.isEmpty() && !sameId.isEmpty() && !awaitingOffer)) { "Choice display task list does not match an observed offer" }
            return exact
        }
        val notHidden: MutableList<ChoiceSnapshot> = sameId.stream()
            .filter(Predicate { c: ChoiceSnapshot -> c.metadata!!.visibility != ChoiceVisibilityEnum.HIDDEN }).toList()
        if (sameId.size > 1 && (display.visibility == ChoiceDisplayEnum.HIDDEN || display.visibility == ChoiceDisplayEnum.HIDING)) {
            val completed =
                notHidden.stream().filter(Predicate { c: ChoiceSnapshot -> c.status == ChoiceStatusEnum.COMPLETED })
                    .toList()
            if (completed.size == 1) return completed
            if (completed.isEmpty()) {
                val alreadyHidden: MutableList<ChoiceSnapshot> = sameId.stream().filter(Predicate { c: ChoiceSnapshot ->
                    c.status == ChoiceStatusEnum.COMPLETED
                            && c.metadata!!.visibility == ChoiceVisibilityEnum.HIDDEN
                }).toList()
                if (!alreadyHidden.isEmpty()) return alreadyHidden // 重复的旧隐藏事件不能隐藏另一名玩家尚未结束的选择。
            }
        }
        if (notHidden.size <= 1) return if (notHidden.isEmpty()) sameId else notHidden
        return notHidden
    }

    private fun invalidateOptions() {
        if (options.availability != OptionsSnapshot.AvailabilityEnum.UNAVAILABLE) options =
            OptionsSnapshot(OptionsSnapshot.AvailabilityEnum.STALE, options.packetId, options.version, options.options)
    }

    private fun observeTerminal(entity: MutableEntity) {
        if (gameEntityId == entity.id
            && ("COMPLETE" == entity.tags.get("STATE") || "FINAL_GAMEOVER" == entity.tags.get("STEP"))
        ) ended = true
    }

    private fun resolvePending() {
        var progress: Boolean
        do {
            progress = false
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                try {
                    if (applyEvent(item.event!!, item.order)) {
                        iterator.remove()
                        progress = true
                    }
                } catch (ex: IllegalArgumentException) {
                    iterator.remove()
                    fail("INVALID_PENDING_EVENT", ex.message)
                }
            }
        } while (progress && !pending.isEmpty())
    }

    private fun entity(id: Int): MutableEntity {
        require(id > 0) { "Entity id must be positive" }
        return entities.getOrPut(id) { MutableEntity(id) }
    }

    private fun resolve(reference: EntityReference?): Int? {
        requireNotNull(reference)
        val entityId = reference.entityId
        if (entityId != null && entityId > 0) return entityId
        if (reference.name == "GameEntity") return gameEntityId
        val playerId = resolvePlayer(reference.name)
        if (playerId != null) {
            return entities.values.firstOrNull { playerId(it) == playerId }?.id
        }
        return entities.values.firstOrNull { it.name.isNotBlank() && it.name == reference.name }?.id
    }

    private fun resolvePlayer(name: String): Int? {
        val result = namedPlayers.get(name)
        if (result != null) return result
        val placeholders = placeholderPlayers.getOrDefault(name, java.util.Set.of<Int>())
        if (placeholders.size == 1) return placeholders.iterator().next()
        entities.values.filter { it.name == name }.firstNotNullOfOrNull { playerId(it) }?.let { return it }
        if (gameType == "GT_BATTLEGROUNDS") {
            // 酒保没有独立玩家名称刷新；裸名称采用其当前 HERO_ENTITY 的显示名称。
            return entities.values.singleOrNull { player ->
                playerId(player) != null && player.tags["BACON_DUMMY_PLAYER"] == "1" &&
                    player.tags["HERO_ENTITY"]?.toInt()?.let { entities[it]?.name } == name
            }?.let { playerId(it) }
        }
        return null
    }

    /** 战斗昵称可先于 HERO_ENTITY 到达；由目标英雄的归属建立别名后重放之前的标签。 */
    private fun bindBattlegroundsHeroOwner(event: TagChanged): Int? {
        if (gameType != "GT_BATTLEGROUNDS" || event.tag != "HERO_ENTITY" || event.entity.entityId != null) return null
        val hero = entities[event.value.toInt()] ?: return null
        if (hero.tags["CARDTYPE"] != "HERO") return null
        val controller = hero.tags["CONTROLLER"]?.toInt() ?: return null
        val player = entities.values.singleOrNull { playerId(it) == controller } ?: return null
        namedPlayers[event.entity.name] = controller
        return player.id
    }

    /**
     * Power.log 可能将一方标记为 UNKNOWN HUMAN PLAYER。只有玩家专属字段
     * 提供了后续名称，且两个已观测玩家实体中恰好剩下一个未命名候选时，
     * 才解析该名称；日志到达顺序不能决定玩家归属。
     */
    private fun bindOnlyUnnamedPlayer(name: String): Int? {
        if (name.isBlank() || isPlaceholderName(name) || name == "GameEntity") return null
        val players = entities.values.filter { playerId(it) != null }
        if (players.size != 2 || playerId(players.get(0)) == playerId(players.get(1))) return null
        val unnamed = players.filter { !namedPlayers.containsValue(playerId(it)) }
        if (unnamed.size != 1) return null
        val player: MutableEntity = unnamed.first()
        val id = requireNotNull(playerId(player))
        namedPlayers.put(name, id)
        player.name = name
        return id
    }

    private fun step(): String {
        val game = entities.get(gameEntityId)
        return (if (game == null) "" else game.tags.getOrDefault("STEP", ""))!!
    }

    private fun recoveredRecruitPlayer(currentPlayer: Int?, sync: SyncStatusEnum): Int? {
        if (gameType != "GT_BATTLEGROUNDS" || sync != SyncStatusEnum.SYNCHRONIZED || currentPlayer == null) return null
        val game = entities[gameEntityId] ?: return null
        if (game.tags["BACON_IN_COMBAT_PHASE"] != "1" || game.tags["STEP"] != "MAIN_ACTION") return null
        val combatStart = game.orders["BACON_IN_COMBAT_PHASE"] ?: return null
        val actionStep = game.orders["STEP"] ?: return null
        val bartender = bartenderPlayer ?: return null
        val hero = entities[bartenderHeroId] ?: return null
        if (bartenderReturnOrder <= combatStart || actionStep <= bartenderReturnOrder ||
            (game.orders["TURN"] ?: -1) >= bartenderReturnOrder || hero.tags["ZONE"] != "PLAY" ||
            bartender.tags["HERO_ENTITY"]?.toIntOrNull() != hero.id || playerId(bartender) == currentPlayer
        ) return null

        // 动作发出后原选项包即失效；已确认的招募阶段持续到本次 MAIN_ACTION 结束。
        if (confirmedRecruitStep == actionStep) return currentPlayer
        if (currentTaskList != null || pendingTaskLists.isNotEmpty() ||
            options.availability != OptionsSnapshot.AvailabilityEnum.AVAILABLE ||
            (options.version?.revision ?: return null) <= combatStart
        ) return null
        val hasShopButton = options.options.any { option ->
            val button = entities[option.entityId] ?: return@any false
            option.type == "POWER" && option.error == "NONE" && button.tags["ZONE"] == "PLAY" &&
                    button.tags["CONTROLLER"]?.toIntOrNull() == currentPlayer &&
                    (button.orders["ZONE"] ?: -1) > combatStart &&
                    BattlegroundsActions.buttonKind(button.cardId) in SHOP_BUTTONS
        }
        if (!hasShopButton) return null
        confirmedRecruitStep = actionStep
        return currentPlayer
    }

    @Synchronized
    fun snapshot(): GameSnapshot {
        // 同一状态版本是不可变的；重复日志流和只读查询不必重新复制全部实体。
        cachedSnapshot?.let { if (it.version.epoch == epoch && it.version.revision == revision) return it }
        var currentPlayer: Int? = null
        var firstPlayer: Int? = null
        var hasTwoPlayers = false
        for (entity in entities.values) {
            entity.updateSnapshot(entitySnapshots)
            val player = playerId(entity) ?: continue
            if (firstPlayer == null) firstPlayer = player
            else if (firstPlayer != player) hasTwoPlayers = true
            if (currentPlayer == null && entity.tags["CURRENT_PLAYER"] == "1") currentPlayer = player
        }
        val step = step()
        val sync = when {
            desynchronized -> SyncStatusEnum.DESYNCHRONIZED
            timelineReset -> SyncStatusEnum.RECOVERING
            ended -> SyncStatusEnum.ENDED
            started && gameEntityId != null && hasTwoPlayers && step.isNotBlank() && pending.isEmpty() ->
                SyncStatusEnum.SYNCHRONIZED
            else -> SyncStatusEnum.RECOVERING
        }
        return GameSnapshot(
            StateVersion(sessionId, epoch, revision),
            entitySnapshots,
            currentPlayer,
            step,
            sync,
            choices,
            // 重建期间照常接收、替换和撤销新选项，待玩家、英雄及重置任务全部恢复后才对外发布。
            if (timelineReset) OptionsSnapshot.unavailable() else options,
            gameType,
            recoveredRecruitPlayer(currentPlayer, sync)
        ).also { cachedSnapshot = it }
    }

    @get:Synchronized
    @get:JvmName("getDecisionReady")
    val isDecisionReady: Boolean
        /**
         * 普通出牌等待当前任务列表和因果块结束，已展示的抉择与换牌可单独处理。
         * 酒馆的因果块可以跨回合打开，按客户端任务结束、招募阶段和完整选项判断交互边界。
         */
        get() {
            val state = snapshot()
            return state.syncStatus == SyncStatusEnum.SYNCHRONIZED && pending.isEmpty()
                    && pendingTaskLists.isEmpty() && ambiguousChoiceDisplays.isEmpty()
                    && if (gameType == "GT_BATTLEGROUNDS") battlegroundsDecisionBoundary(state)
                    else ((currentTaskList == null && blocks.isEmpty()) ||
                            blockChoice(state).isPresent() || blockMulligans(state).isNotEmpty())
        }

    /** 酒馆因果块可能跨回合保持打开；交互边界由客户端任务、选择和招募选项给出。 */
    private fun battlegroundsDecisionBoundary(state: GameSnapshot): Boolean {
        if (currentTaskList != null) return false
        if (blockChoice(state).isPresent()) return true
        if (state.choices.values.any { choice ->
            state.battlegrounds(choice.playerId).heroChoice != null &&
                choice.metadata.visibility in setOf(ChoiceVisibilityEnum.UNKNOWN, ChoiceVisibilityEnum.SHOWN)
        }) return true
        val player = state.currentPlayerId ?: return false
        return state.battlegrounds(player).phase == BattlegroundsView.PhaseEnum.RECRUIT && LegalActions.hasCurrentOptions(state)
    }

    fun isDecisionReady(): Boolean = isDecisionReady

    @Synchronized
    fun markDesynchronized(code: String, message: String?) {
        revision++
        fail(code, message)
    }

    private fun fail(code: String, message: String?) {
        desynchronized = true
        invalidateOptions()
        diagnostics.add(StateDiagnostic(code, if (message == null) "Invalid state" else message))
    }

    @Synchronized
    fun drainDiagnostics(): List<StateDiagnostic> {
        val result = java.util.List.copyOf<StateDiagnostic>(diagnostics)
        diagnostics.clear()
        return result
    }

    /** 回放前先使旧决策失效，不调用真实动作。  */
    @Synchronized
    fun beginRebuild() {
        clearState()
        epoch++
        revision = 0
    }

    @Synchronized
    fun pendingCount(): Int {
        return pending.size
    }

    @Synchronized
    fun blockDepth(): Int {
        return blocks.size
    }

    @Synchronized
    fun pendingTaskListCount(): Int {
        return pendingTaskLists.size
    }

    @Synchronized
    fun hasActiveTaskList(): Boolean = currentTaskList != null

    private fun clearState() {
        clearBartender()
        entities.clear()
        entitySnapshots.clear()
        namedPlayers.clear()
        placeholderPlayers.clear()
        choices.clear()
        blocks.clear()
        pending.clear()
        choiceVisibilityOrders.clear()
        previousTimelineDisplays.clear()
        ambiguousChoiceDisplays.clear()
        pendingTaskLists.clear()
        completedTaskLists.clear()
        diagnostics.clear()
        gameEntityId = null
        gameType = ""
        currentTaskList = null
        cachedSnapshot = null
        started = false
        desynchronized = false
        timelineReset = false
        rebuildingTimeline = false
        resetPlayers = emptySet()
        resetCompletionTask = null
        ended = false
        options = OptionsSnapshot.unavailable()
    }

    private data class Pending(val event: ProtocolEvent, val order: Long)

    private fun clearBartender() {
        bartenderPlayer = null
        bartenderHeroId = null
        bartenderReturnOrder = -1L
        confirmedRecruitStep = null
    }

    private class MutableEntity(id: Int) {
        val id: Int
        var cardId: String? = null
            private set
        var identityOrder: Long = -1
        var name: String = ""
            set(value) {
                if (field != value) {
                    field = value
                    snapshotDirty = true
                }
            }
        private val mutableTags = LinkedHashMap<String, String>()
        val tags: Map<String, String> get() = mutableTags
        val orders: MutableMap<String, Long> = HashMap<String, Long>()
        private var snapshotDirty = true

        init {
            this.id = id
        }

        fun identity(cardId: String?, order: Long) {
            if (order >= identityOrder) {
                if (this.cardId != cardId) {
                    this.cardId = cardId
                    snapshotDirty = true
                }
                identityOrder = order
            }
        }

        fun tag(name: String, value: String, order: Long) {
            if (order >= orders.getOrDefault(name, -1L)!!) {
                if (mutableTags.put(name, value) != value) snapshotDirty = true
                orders.put(name, order)
            }
        }

        fun tagIfAbsent(name: String, value: String) {
            if (mutableTags.putIfAbsent(name, value) == null) snapshotDirty = true
        }

        fun updateSnapshot(snapshots: MutableMap<Int, EntitySnapshot>) {
            if (snapshotDirty) {
                snapshots[id] = EntitySnapshot(id, cardId, name, tags)
                snapshotDirty = false
            }
        }
    }

    companion object {
        private const val MAX_PENDING = 4096
        private val SHOP_BUTTONS =
            setOf(BattlegroundsActions.ButtonKindEnum.REFRESH, BattlegroundsActions.ButtonKindEnum.FREEZE)
        private val PLAYER_TAGS: Set<String> = setOf(
            "PLAYSTATE", "CURRENT_PLAYER", "FIRST_PLAYER", "MULLIGAN_STATE",
            "RESOURCES", "RESOURCES_USED", "TEMP_RESOURCES", "OVERLOAD_OWED", "OVERLOAD_LOCKED",
            "TIMEOUT", "FATIGUE", "NUM_CARDS_DRAWN_THIS_TURN", "MAX_SLOTS_PER_PLAYER_OVERRIDE"
        )

        private fun withVisibility(choice: ChoiceSnapshot, visibility: ChoiceVisibilityEnum): ChoiceSnapshot {
            val metadata = choice.metadata
            return ChoiceSnapshot(
                choice.id, choice.playerId, choice.sourceEntityId, choice.offeredEntityIds,
                choice.chosenEntityIds, choice.minChoices, choice.maxChoices, choice.status,
                ChoiceMetadata(metadata!!.rawType, metadata.rawSource, metadata.taskList, visibility)
            )
        }

        private fun sameOffer(first: ChoiceSnapshot, second: ChoiceSnapshot): Boolean {
            return first.playerId == second.playerId && first.sourceEntityId == second.sourceEntityId
                    && first.offeredEntityIds == second.offeredEntityIds
                    && first.minChoices == second.minChoices && first.maxChoices == second.maxChoices && first.metadata!!.rawType == second.metadata!!.rawType
                    && first.metadata!!.rawSource == second.metadata!!.rawSource
                    && first.metadata!!.taskList == second.metadata!!.taskList
        }

        private fun optionId(entity: EntityReference?): Int? {
            return if (entity != null && entity.entityId != null && entity.entityId!! > 0) entity.entityId else null
        }

        private fun optionRaw(entity: EntityReference?): String {
            return if (entity == null) "" else entity.raw()
        }

        private fun target(target: OptionTarget): OptionsSnapshot.Target {
            return OptionsSnapshot.Target(
                target.index,
                optionId(target.entity),
                optionRaw(target.entity),
                target.error,
                target.errorParam
            )
        }

        private fun option(option: ProtocolEvent.Option): OptionsSnapshot.Option {
            return OptionsSnapshot.Option(
                option.index,
                option.type,
                optionId(option.entity),
                optionRaw(option.entity),
                option.error,
                option.errorParam,
                option.targets.stream()
                    .map<OptionsSnapshot.Target>(Function { target: OptionTarget? -> Companion.target(target!!) })
                    .toList(),
                option.subOptions.stream().map<OptionsSnapshot.SubOption>(Function { sub: ProtocolEvent.SubOption? ->
                    OptionsSnapshot.SubOption(
                        sub!!.index,
                        optionId(sub.entity),
                        optionRaw(sub.entity),
                        sub.error,
                        sub.errorParam,
                        sub.targets.stream()
                            .map<OptionsSnapshot.Target>(Function { target: OptionTarget? -> Companion.target(target!!) })
                            .toList(),
                        sub.powerKeyword
                    )
                }).toList(),
                option.powerKeyword
            )
        }

        private fun isPlaceholderName(name: String): Boolean {
            return name == "UNKNOWN HUMAN PLAYER" || name == "UNKNOWN ENTITY"
        }

        private fun playerId(entity: MutableEntity): Int? {
            if (entity.tags["CARDTYPE"] != "PLAYER") return null
            return entity.tags["PLAYER_ID"]?.toInt()?.takeIf { it > 0 }
        }

        /** 仅在核心内部共享；不能用当前回合玩家代替选择的所有者。  */
        fun blockChoice(state: GameSnapshot): Optional<ChoiceSnapshot> {
            val offered = state.choices.values.filter { it.status == ChoiceStatusEnum.OFFERED }
            if (offered.size != 1) return Optional.empty<ChoiceSnapshot>()
            val choice: ChoiceSnapshot = offered.first()
            if (choice.kind != ChoiceKindEnum.GENERAL || choice.metadata!!.visibility != ChoiceVisibilityEnum.SHOWN || state.player(
                    choice.playerId
                ).entity == null
                || !ChoiceView.choice(state, choice.playerId, choice.id).complete
            ) return Optional.empty<ChoiceSnapshot>()
            // 缺失或零值来源明确表示没有来源；保留的未解析引用不等同于缺失。
            if (choice.sourceEntityId == null && choice.metadata!!.rawSource != null && ("0" != choice.metadata!!.rawSource)) return Optional.empty<ChoiceSnapshot>()
            return Optional.of<ChoiceSnapshot>(choice)
        }

        /** 同一个初始化效果块内，双方可以分别等待各自的换牌输入。  */
        fun blockMulligans(state: GameSnapshot): List<ChoiceSnapshot> {
            if ("BEGIN_MULLIGAN" != state.step) return emptyList()
            val offered = state.choices.values.filter { it.status == ChoiceStatusEnum.OFFERED }
            for (choice in offered) {
                val player = state.player(choice.playerId)
                val visibility = choice.metadata!!.visibility
                if (choice.kind != ChoiceKindEnum.MULLIGAN || player.entity == null
                    || "DONE" == player.mulliganState
                    || (visibility != ChoiceVisibilityEnum.UNKNOWN && visibility != ChoiceVisibilityEnum.SHOWN)
                ) return java.util.List.of<ChoiceSnapshot>()
                val view = ChoiceView.mulligan(state, choice.playerId)
                if (!view.complete || view.candidates.stream()
                        .anyMatch(Predicate { card: EntitySnapshot? ->
                            !card!!.isIn(ZoneEnum.HAND) || !card.isControlledBy(
                                choice.playerId
                            )
                        })
                ) return java.util.List.of<ChoiceSnapshot>()
                if (choice.sourceEntityId == null && choice.metadata!!.rawSource != null && ("0" != choice.metadata!!.rawSource)) return java.util.List.of<ChoiceSnapshot>()
            }
            return java.util.List.copyOf(offered)
        }
    }
}
