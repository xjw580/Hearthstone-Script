package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.api.GameAction.*
import club.xiaojiawei.hs.log.EntityReference
import club.xiaojiawei.hs.log.EventCursor
import club.xiaojiawei.hs.log.EventInterval
import club.xiaojiawei.hs.log.ProtocolEvent
import club.xiaojiawei.hs.log.ProtocolEvent.*
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.Predicate
import java.util.regex.Pattern
import kotlin.math.max

/**
 * 将一个待确认动作意图与后续协议观测关联。OBSERVED
 * 表示日志已记录匹配的游戏动作；Power.log 不含宿主动作标识，
 * 无法证明该动作由本宿主的输入触发。此处不发送或重试输入。
 * 从输入会话开始，按顺序提供每一帧核心观测。

 * @author 肖嘉威
 * @date 2026/10/24
 */
class ActionLogTracker {
    enum class StatusEnum {
        WAITING, OBSERVED, UNKNOWN, UNSUPPORTED,
        /**
         * 动作已接受并等待选择，但指定落位未获证实，不能作为完整日志确认证据。
         */
        ACCEPTED_AWAITING_CHOICE
    }

    class Evidence(event: ProtocolEvent, description: String) {
        val event: ProtocolEvent
        val description: String

        init {
            this.event = event
            this.description = description
        }

        fun event() = event
        fun description() = description
        override fun equals(other: Any?): Boolean =
            other is Evidence && event == other.event && description == other.description

        override fun hashCode() = java.util.Objects.hash(event, description)
        override fun toString() = "Evidence(event=$event, description=$description)"
    }

    data class PhaseDeadline(val at: Instant, val description: String)

    class Confirmation(
        actionId: String,
        action: GameAction,
        beforeVersion: StateVersion,
        status: StatusEnum,
        evidence: List<Evidence>,
        reason: String,
        val phaseDeadline: PhaseDeadline? = null,
    ) {
        val actionId: String
        val action: GameAction
        val beforeVersion: StateVersion
        val status: StatusEnum
        val evidence: List<Evidence>
        val reason: String

        init {
            this.reason = reason
            this.status = status
            this.beforeVersion = beforeVersion
            this.action = action
            this.actionId = actionId
            var evidence = evidence
            evidence = java.util.List.copyOf<Evidence>(evidence)
            this.evidence = evidence
        }

        fun actionId() = actionId
        fun action() = action
        fun beforeVersion() = beforeVersion
        fun status() = status
        fun evidence() = evidence
        fun reason() = reason
        override fun equals(other: Any?): Boolean =
            other is Confirmation && actionId == other.actionId && action == other.action && beforeVersion == other.beforeVersion && status == other.status && evidence == other.evidence && reason == other.reason && phaseDeadline == other.phaseDeadline

        override fun hashCode() =
            java.util.Objects.hash(actionId, action, beforeVersion, status, evidence, reason, phaseDeadline)

        override fun toString() =
            "Confirmation(actionId=$actionId, action=$action, beforeVersion=$beforeVersion, status=$status, evidence=$evidence, reason=$reason)"
    }

    private val sequences: MutableMap<String, Long> = HashMap<String, Long>()
    private val choices: MutableMap<ChoiceOwnerKey?, ChoicesOffered> = HashMap<ChoiceOwnerKey?, ChoicesOffered>()
    private var latestFrame: GameLogSession.Frame? = null
    private var blockDepth = 0
    private var currentTaskList: Int? = null
    private var pending: Pending? = null
    private var confirmation: Confirmation? = null

    /**
     * 每帧只处理一次，通过来源序列号排除旧事件及重复事件；
     * 版本递增本身不能确认动作。纪元、会话改变或状态不同步时，
     * 使待确认观测失效，不推定动作成功。
     */
    @Synchronized
    fun observe(frame: GameLogSession.Frame, now: Instant) {
        Objects.requireNonNull<GameLogSession.Frame>(frame, "frame")
        expire(Objects.requireNonNull<Instant>(now, "now"))
        val next: StateVersion? = frame!!.snapshot.version
        val previous = if (latestFrame == null) null else latestFrame!!.snapshot.version
        if (previous != null && previous.sessionId == next!!.sessionId
            && (next.epoch < previous.epoch || next.epoch == previous.epoch && next.revision < previous.revision)
        ) {
            cancel("observation frame arrived out of order")
            return
        }
        val newOrigin = previous == null || !sameOrigin(previous, next)
        if (newOrigin) {
            cancel("input session or epoch changed before matching evidence arrived")
            sequences!!.clear()
            choices!!.clear()
            blockDepth = 0
            currentTaskList = null
        } else if (previous.equals(next)) {
            if (!latestFrame!!.snapshot.equals(frame.snapshot)) {
                cancel("different snapshots reuse the same observed version")
                return
            }
            // GameState 的受理信号不改变棋盘版本。
            if (frame.events.none { it is ActionResponse }) {
                latestFrame = frame
                matchPlaySuspendedForChoice()
                return
            }
        }
        latestFrame = frame
        if (frame.snapshot.syncStatus == SyncStatusEnum.DESYNCHRONIZED) {
            cancel("input became desynchronized before matching evidence arrived")
        }

        // 中途建立的执行会话从当前历史恢复边界和选择上下文，旧事件不作为新动作的证据。
        val retained = if (newOrigin) frame.history.eventsSince(
            EventCursor(frame.snapshot.version.sessionId, frame.snapshot.version.epoch, 0)
        ) as? EventInterval.Available else null
        val events = retained?.events?.takeIf { it.isNotEmpty() }?.map { it.protocol } ?: frame.events
        var start = 0
        for (i in events.indices) {
            if (events[i] is GameCreated) start = i
        }
        val previousSequences = java.util.Map.copyOf<String, Long>(sequences)
        for (i in start..<events.size) {
            val event = events[i]
            if (previous == next && event !is ActionResponse) continue
            if (event is TimelineResetObserved && event.authoritative && event.marker == ResetMarkerEnum.GAME_RESET_BLOCK)
                blockDepth = 0
            val source: String? = source(event)
            if (source == null) continue
            val sequence = event!!.record().sequence()
            if (sequence <= previousSequences.getOrDefault(source, -1L)!!) continue
            sequences!!.merge(source, sequence) { a: Long?, b: Long? -> Math.max(a!!, b!!) }
            if (event is ChoicesOffered) {
                if (pending != null && pending!!.choiceContext != null && event.choiceId == pending!!.choiceContext!!.choiceId && event.playerName() == pending!!.choiceContext!!.playerName()
                    && !sameOffer(pending!!.choiceContext, event)
                ) {
                    cancel("choice offer was replaced before matching selection evidence arrived")
                }
                choices!!.put(ChoiceOwnerKey(event.playerName(), event.choiceId), event)
            }

            val active = pending?.takeIf {
                sameOrigin(it.before.version, next) && next!!.revision > it.before.version.revision &&
                        sequence > it.fence.getOrDefault(source, Long.MAX_VALUE) &&
                        frame.snapshot.syncStatus != SyncStatusEnum.DESYNCHRONIZED
            }
            val eligible = active != null
            if (active != null && !active.acceptanceOnly) {
                if (active.block == null) {
                    when (event) {
                        is OptionSent -> if (active.matchesSubmission(event)) active.submitted(event, now)
                        is ActionResponse -> if (active.matchesResponse(event)) active.accepted(event, now)
                        else -> Unit
                    }
                } else if (blockDepth >= active.blockDepth &&
                    (event is BlockStarted || event is BlockEnded || event is TagChanged ||
                            event is EntityUpsert || event is EntityHidden || event is DamageObserved)
                ) active.progress(now)
            }
            if (event is TaskListStarted) currentTaskList = event.taskList
            if (event is GameCreated) currentTaskList = event.taskList
            if (event is BlockStarted) {
                if (active?.block != null) active.placementOpen = false
                if (active != null && active.matchesBlock(event, blockDepth == 0) &&
                    (active.requestedPosition == null || active.block == null)
                ) {
                    active.block = event
                    active.blockDepth = blockDepth + 1
                    active.blockTaskList = currentTaskList
                    if (!active.acceptanceOnly) active.progress(now)
                }
                blockDepth++
            } else if (event is BlockEnded) {
                if (eligible && pending!!.before.gameType != "GT_BATTLEGROUNDS" && pending!!.block != null && pending!!.blockDepth == blockDepth && pending!!.placementMatches && magneticMatches() &&
                    (pending!!.action !is Trade || pending!!.tradeObserved) &&
                    (pending!!.action !is Forge || pending!!.forgeEvidence != null)) {
                    observed(
                        listOf(
                            Evidence(pending!!.block!!, "matching action block began"),
                            Evidence(event, "matching action block closed")
                        ) + pending!!.placementEvidence + listOfNotNull(pending!!.forgeEvidence),
                        "matching game action block was observed, without input-causality attestation"
                    )
                }
                val unresolved = pending
                if (eligible && unresolved?.action is PlayCard && unresolved.block != null &&
                    unresolved.before.gameType != "GT_BATTLEGROUNDS" && unresolved.blockDepth == blockDepth
                ) {
                    cancel("出牌动作已结束，日志未确认指定落位或磁力合体")
                }
                val forge = pending?.takeIf { it.action is Forge && it.blockDepth == blockDepth }
                if (forge != null) {
                    forge.block = null
                    forge.forgeEvidence = null
                }
                blockDepth = max(0, blockDepth - 1)
            } else if (event is TaskListEnded) {
                if (eligible) matchBattlegroundsTask(event)
                if (currentTaskList == event.taskList) currentTaskList = null
            } else if (eligible && event is ChoiceVisibilityChanged) {
                pending!!.choiceDisplays!!.put(event.choiceId, event)
            } else if (eligible && event is EntitiesChosen) {
                matchChoice(event)
            } else if (eligible && event is TagChanged) {
                val trade = pending!!.action as? Trade
                if (trade != null && pending!!.block != null && event.entity.entityId == trade.entityId &&
                    event.tag == "IS_USING_TRADE_OPTION" && event.value == "1") pending!!.tradeObserved = true
                val forge = pending!!.action as? Forge
                if (forge != null && pending!!.block != null && blockDepth >= pending!!.blockDepth &&
                    event.entity.entityId == forge.entityId &&
                    event.tag == "IS_USING_FORGE_OPTION" && event.value == "1")
                    pending!!.forgeEvidence = Evidence(event, "source used the forge option in the matching DECK_ACTION block")
                matchInitialPlacement(event)
                if (pending!!.action is Concede) matchConcede(event)
                else matchTurnExit(event)
            }
        }
        matchPlaySuspendedForChoice()
        confirmPlayStart()
    }

    private fun confirmPlayStart() {
        val current = pending ?: return
        val play = current.action as? PlayCard ?: return
        val start = current.block ?: return
        if (current.acceptanceOnly || current.before.gameType == "GT_BATTLEGROUNDS" ||
            !current.placementMatches || play.magneticTargetEntityId != null || play.targetEntityIds.size > 1
        ) return
        observed(
            listOf(Evidence(start, "匹配到出牌动作的起始记录")) + current.placementEvidence,
            "日志已确认出牌，效果可能仍在结算"
        )
    }

    /** 登记动作并立即开始确认计时，适用于调用方已完成输入的情况。 */
    @Synchronized
    fun begin(
        actionId: String, action: GameAction, beforeFrame: GameLogSession.Frame,
        localPlayerId: Int, sentAt: Instant, timeout: Duration
    ): Confirmation {
        val registered = begin(actionId, action, beforeFrame, localPlayerId)
        sent(actionId, sentAt, timeout)
        return registered
    }

    /** 输入前登记日志证据边界；完成全部输入后由 [sent] 启动确认计时。 */
    @Synchronized
    fun begin(
        actionId: String, action: GameAction, beforeFrame: GameLogSession.Frame,
        localPlayerId: Int
    ): Confirmation = register(actionId, action, beforeFrame, localPlayerId, false)

    /**
     * 仅追踪出牌或技能被接受的事实，供宿主处理其后续选择；不证明指定插槽结果。
     * 保留原动作与标识，调用方不得将此结果冒充未要求的日志确认。
     */
    @Synchronized
    fun beginAcceptance(
        actionId: String, action: GameAction, beforeFrame: GameLogSession.Frame,
        localPlayerId: Int
    ): Confirmation = register(actionId, action, beforeFrame, localPlayerId, true)

    private fun register(
        actionId: String, action: GameAction, beforeFrame: GameLogSession.Frame,
        localPlayerId: Int, acceptanceOnly: Boolean
    ): Confirmation {
        check(pending == null) { "an action is already awaiting log evidence" }
        require(!(actionId == null || actionId.isBlank())) { "actionId must not be blank" }
        Objects.requireNonNull<GameAction>(action, "action")
        Objects.requireNonNull<GameLogSession.Frame>(beforeFrame, "beforeFrame")
        val before = beforeFrame!!.snapshot
        val plan = prepare(action, beforeFrame, localPlayerId, acceptanceOnly)
        if (plan!!.reason != null) {
            val rejected = Confirmation(
                actionId,
                action,
                before!!.version,
                StatusEnum.UNSUPPORTED,
                mutableListOf<Evidence>(),
                plan.reason
            )
            confirmation = rejected
            return rejected
        }
        pending = Pending(
            action,
            before,
            requireNotNull(player(before, localPlayerId)),
            plan,
            java.util.Map.copyOf<String, Long>(sequences),
            if (plan.choiceId == null) null else choiceContext(player(before, localPlayerId), plan.choiceId),
            acceptanceOnly
        )
        val waiting = Confirmation(
            actionId,
            action,
            before!!.version,
            StatusEnum.WAITING,
            mutableListOf<Evidence>(),
            "awaiting matching protocol evidence"
        )
        confirmation = waiting
        return waiting
    }

    /** 发送完成后按指定时长建立期限，零时长在下次观测时到期；终态及迟到通知不改变当前动作。 */
    @Synchronized
    fun sent(actionId: String, sentAt: Instant, timeout: Duration) {
        val current = pending ?: return
        if (confirmation?.actionId != actionId || current.deadline != null) return
        if (current.phaseDeadline == null) current.deadline = sentAt.plus(timeout)
    }

    @Synchronized
    fun result(): Optional<Confirmation> {
        val current = confirmation ?: return Optional.empty()
        val active = pending ?: return Optional.of(current)
        val deadline = active.phaseDeadline ?: return Optional.of(current)
        if (deadline == current.phaseDeadline) return Optional.of(current)
        val update = Confirmation(
            current.actionId, current.action, current.beforeVersion, current.status,
            active.receipts(), current.reason, deadline
        )
        confirmation = update
        return Optional.of(update)
    }

    @Synchronized
    fun choiceType(playerId: Int, choiceId: Int): Optional<String> {
        val choice =
            if (latestFrame == null) null else choiceContext(player(latestFrame!!.snapshot, playerId), choiceId)
        return if (choice == null) Optional.empty<String>() else Optional.of<String>(choice.choiceType())
    }

    private class ChoiceOwnerKey(playerName: String?, choiceId: Int) {
        val playerName: String?
        val choiceId: Int

        init {
            this.playerName = playerName
            this.choiceId = choiceId
        }

        fun playerName() = playerName
        fun choiceId() = choiceId
        override fun equals(other: Any?): Boolean =
            other is ChoiceOwnerKey && playerName == other.playerName && choiceId == other.choiceId

        override fun hashCode() = java.util.Objects.hash(playerName, choiceId)
        override fun toString() = "ChoiceOwnerKey(playerName=$playerName, choiceId=$choiceId)"
    }

    private fun choiceContext(player: EntitySnapshot?, choiceId: Int): ChoicesOffered? {
        return if (player == null) null else choices!!.get(ChoiceOwnerKey(player.name, choiceId))
    }

    /** 超时表示结果未知，不代表拒绝、成功或允许重试。  */
    @Synchronized
    fun expire(now: Instant) {
        Objects.requireNonNull<Instant>(now, "now")
        val current = pending ?: return
        val deadline = current.phaseDeadline?.at ?: current.deadline ?: return
        if (!now.isBefore(deadline)) cancel(current.phaseDeadline?.description ?: "日志确认超时")
    }

    @Synchronized
    fun cancel(reason: String) {
        Objects.requireNonNull<String>(reason, "reason")
        if (pending != null) {
            confirmation = Confirmation(
                confirmation!!.actionId, confirmation!!.action, confirmation!!.beforeVersion,
                StatusEnum.UNKNOWN, pending!!.receipts(), reason, pending?.phaseDeadline
            )
            pending = null
        }
    }

    @Synchronized
    fun cancel(actionId: String, reason: String) {
        if (confirmation?.actionId == actionId) cancel(reason)
    }

    /** 只清除终态结果，保留观测上下文及来源序列边界。  */
    @Synchronized
    fun clear() {
        check(pending == null) { "cancel a pending action before clearing it" }
        confirmation = null
    }

    private fun prepare(
        action: GameAction,
        beforeFrame: GameLogSession.Frame,
        localPlayerId: Int,
        acceptanceOnly: Boolean
    ): Plan {
        val snapshot = beforeFrame!!.snapshot
        if (action is PlayCard && action.magneticTargetEntityId != null && Magnetic.target(snapshot, localPlayerId, action) == null)
            return Plan.unsupported("磁力合体目标与来源不匹配")
        if (if (acceptanceOnly) action !is PlayCard && action !is UsePower else !supported(action, snapshot.gameType))
            return Plan.unsupported("当前模式不支持此动作的协议确认")
        if (latestFrame == null || !latestFrame!!.snapshot.equals(snapshot)) return Plan.Companion.unsupported("observe the exact pre-dispatch frame first")
        if (!beforeFrame.decisionReady || !latestFrame!!.decisionReady || snapshot!!.syncStatus != SyncStatusEnum.SYNCHRONIZED) return Plan.Companion.unsupported(
            "a synchronized decision boundary is required"
        )
        if (blockDepth != 0 && snapshot.gameType != "GT_BATTLEGROUNDS") {
            val choice: Optional<ChoiceSnapshot> = GameStateReducer.blockChoice(snapshot)
            val general = action is GameAction.Choose && choice.isPresent()
                    && choice.get().playerId == localPlayerId && choice.get().id == action.choiceId
            val mulligan = action is Mulligan && GameStateReducer.blockMulligans(snapshot).stream()
                .anyMatch { offer: ChoiceSnapshot? -> Companion.validChoice(offer, localPlayerId, action.entityIds) }
            if (!general && !mulligan) return Plan.Companion.unsupported("only a complete matching GENERAL choice or mulligan may proceed inside an active block")
        }
        if (!sequences!!.containsKey("Power")) return Plan.Companion.unsupported("no Power event sequence fence has been observed")
        val player: EntitySnapshot? = player(snapshot, localPlayerId)
        if (player == null) return Plan.Companion.unsupported("local player entity is unknown or ambiguous")
        if (action is Concede) {
            if (mutableSetOf<String>("CONCEDED", "LOST", "WON", "TIED").contains(
                    player.tags.getOrDefault("PLAYSTATE", "")
                )
            ) return Plan.Companion.unsupported("the local player is already in a terminal play state")
            return Plan(null, null, null, null)
        }

        if (action is SelectHero) {
            val offered = snapshot.battlegrounds(localPlayerId).heroChoice
            if (offered == null || offered.id != action.choiceId || !offered.offeredEntityIds.contains(action.entityId) ||
                !contextMatches(choiceContext(player, action.choiceId), offered, snapshot, player)
            )
                return Plan.unsupported("需要匹配完整英雄选择记录")
            return Plan(action.choiceId, null, null, null)
        }
        if (action is GameAction.Choose) {
            val offered = snapshot.choice(localPlayerId, action.choiceId)
            val context = choiceContext(player, action.choiceId)
            if (!Companion.validChoice(
                    offered,
                    localPlayerId,
                    action.entityIds
                ) || context == null || offered!!.kind != ChoiceKindEnum.GENERAL || offered.metadata
                    .visibility != ChoiceVisibilityEnum.SHOWN || !contextMatches(context, offered, snapshot, player)
            ) {
                return Plan.Companion.unsupported("a shown GENERAL choice with its complete matching offer context is required")
            }
            return Plan(action.choiceId, null, null, null)
        }
        if (action is Mulligan) {
            if (snapshot.step != "BEGIN_MULLIGAN") return Plan.Companion.unsupported("mulligan phase is not observed")
            if (action.entityIds.stream()
                    .anyMatch { id: Int? -> Companion.knownMulliganCoin(snapshot, id!!) }
            ) return Plan.Companion.unsupported("the observed Coin is not a replaceable opening-hand card")
            val offered = snapshot.choices.values.stream()
                .filter { c: ChoiceSnapshot? -> Companion.validChoice(c, localPlayerId, action.entityIds) }
                .filter { c: ChoiceSnapshot? ->
                    c!!.kind == ChoiceKindEnum.MULLIGAN && (c.metadata
                        .visibility == ChoiceVisibilityEnum.UNKNOWN || c.metadata
                        .visibility == ChoiceVisibilityEnum.SHOWN)
                            && contextMatches(choiceContext(player, c.id), c, snapshot, player)
                }.toList()
            if (offered.size != 1) return Plan.Companion.unsupported("exactly one matching local mulligan offer is required")
            return Plan(offered.first().id, null, null, null)
        }
        if (snapshot.step != "MAIN_ACTION" || snapshot.currentPlayerId != localPlayerId) {
            return Plan.Companion.unsupported("the configured local player must be in its action phase")
        }
        if (action is GameAction.EndTurn) {
            val games =
                snapshot.entities.values.stream().filter { e: EntitySnapshot? -> e!!.name == "GameEntity" }
                    .toList()
            if (games.size != 1 || Companion.integer(
                    games.first().tags.get("TURN")
                ) == null
            ) return Plan.Companion.unsupported("the current game turn number is unknown")
            return ActionLogTracker.Plan(null, games.first().id, games.first().tags.get("TURN"), null)
        }
        if (snapshot.gameType == "GT_BATTLEGROUNDS") {
            if (snapshot.battlegrounds(localPlayerId).phase != BattlegroundsView.PhaseEnum.RECRUIT)
                return Plan.unsupported("酒馆动作需要招募阶段")
            val source = BattlegroundsActions.protocolSource(snapshot, localPlayerId, action)
                ?: return Plan.unsupported("未找到酒馆动作的协议来源")
            return Plan(null, null, null, null, source)
        }
        val sourceId: Int = when (action) {
            is Trade -> action.entityId
            is Forge -> action.entityId
            is PlayCard -> action.entityId
            is Attack -> action.attackerId
            is UsePower -> action.entityId
            else -> throw IllegalStateException("unsupported action shape")
        }
        val source = snapshot.entities.get(sourceId)
        if (source == null || !source.isControlledBy(localPlayerId)) {
            return Plan.Companion.unsupported("source entity is not observed under local control")
        }
        if (action is Trade && (source.zone != ZoneEnum.HAND || !source.isTradeable))
            return Plan.unsupported("交易来源必须是可交易手牌")
        if (action is Forge && (source.zone != ZoneEnum.HAND || !source.isForge))
            return Plan.unsupported("锻造来源必须是可锻造手牌")
        if (action is PlayCard && (source.zone != ZoneEnum.HAND || source.cardId.isBlank())) return Plan.Companion.unsupported(
            "a known source card in hand is required"
        )
        if (!acceptanceOnly && action is PlayCard && action.position != null &&
            source.cardType != CardTypeEnum.MINION && source.cardType != CardTypeEnum.LOCATION
        ) return Plan.unsupported("specified placement requires a minion or location in hand")
        if (action is UsePower && action.abilityEntityId != null &&
            MinionAbilities.index(snapshot, action.entityId, action.abilityEntityId!!) == null)
            return Plan.unsupported("能力实体不属于当前场上随从")
        if (action is UsePower && action.abilityEntityId == null && ((!source.isLaunchpad && source.cardType !in setOf(CardTypeEnum.HERO_POWER, CardTypeEnum.LOCATION)) || source.zone != ZoneEnum.PLAY)
        ) return Plan.Companion.unsupported("power source must be an observed hero power, location or launchpad in play")
        if (action is Attack) {
            val victim = snapshot.entities.get(action.targetId)
            if (!combatEntity(source) || !combatEntity(victim)) return Plan.Companion.unsupported("attack source and target must be observed heroes or minions in play")
        }
        val target: Int? = target(action)
        if (target != null && !snapshot.entities
                .containsKey(target)
        ) return Plan.Companion.unsupported("target entity is unknown")
        return Plan(null, null, null, null, sourceId)
    }

    private fun Pending.matchesResponse(event: ActionResponse): Boolean {
        val sent = submission ?: return false
        if (event.record().sequence <= sent.record.sequence || response != null) return false
        return when (val signal = event.signal) {
            is BlockStarted -> matchesBlock(signal, event.topLevel)
            is TagChanged -> action is EndTurn && isTurnExit(signal)
            else -> false
        }
    }

    private fun Pending.matchesBlock(event: BlockStarted, topLevel: Boolean): Boolean {
        val sourceId = plan.protocolSourceId ?: return false
        val tavern = before.gameType == "GT_BATTLEGROUNDS"
        if ((!topLevel && !tavern) || event.entity?.entityId != sourceId ||
            event.target?.entityId != (target(action) ?: 0)
        ) return false
        if (action is PlayCard && action.choiceEntityId != null) {
            val branch = before.options.options.filter { it.entityId == sourceId }.flatMap { it.subOptions }
                .singleOrNull { it.entityId == action.choiceEntityId } ?: return false
            if (event.subOption != branch.index) return false
        }
        if (tavern) return event.type == if (action is MoveMinion) "MOVE_MINION" else "PLAY"
        return when (action) {
            is Trade, is Forge -> event.type == "DECK_ACTION"
            is PlayCard -> event.type == "PLAY"
            is Attack -> event.type == "ATTACK"
            is UsePower -> {
                val ability = action.abilityEntityId
                if (ability != null && event.subOption != MinionAbilities.index(before, sourceId, ability)) return false
                val source = before.entities[sourceId]
                event.type == "PLAY" || event.type == "POWER" &&
                        (source?.cardType == CardTypeEnum.LOCATION || source?.isLaunchpad == true)
            }

            else -> false
        }
    }

    /**
     * 只记录本次 PLAY 直属初始入场后的第一个正位置，后续效果或被动位移不能补充落位证据。
     */
    private fun matchInitialPlacement(change: TagChanged) {
        val action = pending ?: return
        if (!action.placementOpen || action.block == null || blockDepth != action.blockDepth ||
            change.entity.entityId != (action.action as PlayCard).entityId
        ) return
        when (change.tag) {
            "ZONE" -> if (change.value == "PLAY" && action.placementEntry == null) {
                action.placementEntry = change
            } else {
                action.placementOpen = false
            }
            "ZONE_POSITION" -> if (action.placementEntry != null && (change.value.toIntOrNull() ?: 0) > 0) {
                action.placementPosition = change
                action.placementOpen = false
            }
        }
    }

    /**
     * 酒馆 PLAY 因果块可能跨多个招募任务保持开放。确认匹配动作所在的渲染任务，
     * 不等待不存在的 BLOCK_END，也不把其它任务结束或单纯属性变化当作动作证据。
     */
    private fun matchBattlegroundsTask(end: TaskListEnded) {
        val action = pending ?: return
        if (action.before.gameType != "GT_BATTLEGROUNDS" || action.block == null ||
            action.blockTaskList != end.taskList
        ) return
        if (!action.acceptanceOnly && !magneticMatches()) return
        val position = if (action.acceptanceOnly) null else when (val intent = action.action) {
            is MoveMinion -> intent.entityId to intent.position
            is PlayCard -> intent.position?.takeIf { intent.magneticTargetEntityId == null }?.let { intent.entityId to it }
            else -> null
        }
        if (position != null && latestFrame!!.snapshot.entities[position.first]?.zonePosition != position.second + 1)
            return
        observed(
            listOf(
                Evidence(action.block!!, "酒馆动作来源、目标和类型匹配"),
                Evidence(end, "匹配动作所在渲染任务已完成")
            ),
            "日志已确认酒馆动作；不据此推定后续效果全部结算完成"
        )
    }

    private fun magneticMatches(): Boolean {
        val pending = pending ?: return false
        if (pending.acceptanceOnly) return true
        val play = pending.action as? PlayCard ?: return true
        val targetId = play.magneticTargetEntityId ?: return true
        val after = latestFrame?.snapshot ?: return false
        val source = after.entities[play.entityId] ?: return false
        val target = after.entities[targetId] ?: return false
        if (source.zone in setOf(ZoneEnum.HAND, ZoneEnum.PLAY, ZoneEnum.UNKNOWN) ||
            target.zone != ZoneEnum.PLAY || target.controllerId != pending.before.entities[targetId]?.controllerId) return false
        return after.entities.values.any {
            it.tags["ATTACHED"] == targetId.toString() && it.tags["CREATOR"] == play.entityId.toString() &&
                    pending.before.entities[it.id]?.tags?.get("ATTACHED") != targetId.toString()
        }
    }

    /** 效果需要新的交互选择时，可以在效果结束前观测到动作已被接受。  */
    private fun matchPlaySuspendedForChoice() {
        if (pending == null || pending!!.block == null || blockDepth < pending!!.blockDepth || !latestFrame!!.decisionReady || latestFrame!!.snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED || !sameOrigin(
                pending!!.before!!.version,
                latestFrame!!.snapshot.version
            )
        ) return
        val sourceId: Int
        val action = pending!!.action
        if (action is PlayCard) sourceId = action.entityId
        else if (action is UsePower) sourceId = action.entityId
        else return
        val state = latestFrame!!.snapshot
        val choice = GameStateReducer.blockChoice(state!!).orElse(null)
        if (choice == null || pending!!.before!!.choices.containsKey(choice.key)
            || (choice.sourceEntityId != sourceId) || (integer(
                pending!!.player!!.tags.get("PLAYER_ID")
            ) != choice.playerId)
        ) return
        val owner: EntitySnapshot? = player(state, choice.playerId)
        if (owner == null || owner.id != pending!!.player!!.id || !uniquePlayerName(
                state,
                owner,
                pending!!.player!!.name
            )
        ) return
        val offer = choiceContext(owner, choice.id) ?: return
        val display = pending!!.choiceDisplays!!.get(choice.id)
        if (!contextMatches(
                offer,
                choice,
                state,
                owner
            ) || display == null || display.visibility != ProtocolEvent.ChoiceDisplayEnum.SHOWN || display.taskList != null && display.taskList != offer!!.taskList || ("Power" != source(
                offer
            )) || ("Power" != source(pending!!.block!!)) || ("Power" != source(display))
        ) return
        val fence = pending!!.fence!!.getOrDefault("Power", java.lang.Long.MAX_VALUE)!!
        val offeredAt = offer!!.record().sequence()
        val playedAt = pending!!.block!!.record().sequence()
        if (offeredAt <= fence || playedAt <= fence || display.record().sequence() <= Math.max(
                offeredAt,
                playedAt
            )
        ) return
        val evidence = listOf(
            Evidence(pending!!.block!!, "matching top-level action block began and remains active"),
            Evidence(offer, "new complete choice belongs to the played source and player"),
            Evidence(display, "matching choice was explicitly shown after action block and offer")
        )
        if (pending!!.placementMatches && magneticMatches()) {
            observed(
                evidence + pending!!.placementEvidence,
                "matching play was accepted and its effect is suspended awaiting choice input; effect resolution is not complete, without input-causality attestation"
            )
        } else {
            val current = checkNotNull(confirmation)
            confirmation = Confirmation(
                current.actionId, current.action, current.beforeVersion,
                StatusEnum.ACCEPTED_AWAITING_CHOICE, evidence,
                "动作已接受并等待选择，但日志未确认请求的初始落位"
            )
            pending = null
        }
    }

    private fun matchChoice(chosen: EntitiesChosen?) {
        if (pending!!.plan!!.choiceId == null || chosen!!.choiceId != pending!!.plan!!.choiceId || (chosen.playerName() != pending!!.player!!.name)) return
        if (!sameOffer(pending!!.choiceContext, choiceContext(pending!!.player, chosen.choiceId))
            || !contextMatches(
                pending!!.choiceContext,
                latestFrame!!.snapshot.choice(
                    integer(pending!!.player!!.tags.get("PLAYER_ID"))!!,
                    chosen.choiceId
                ),
                latestFrame!!.snapshot,
                pending!!.player
            )
        ) {
            cancel("selection evidence no longer matches the original complete choice context")
            return
        }
        val matches: Boolean
        val action = pending!!.action
        if (action is Mulligan) {
            // SDK 动作指定要替换的牌，客户端日志报告最终保留的起手牌。
            val retained: HashSet<Int>? = HashSet<Int>(pending!!.choiceContext!!.entityIds)
            retained!!.removeAll(action.entityIds)
            // 正式客户端的普通确认会排除单独处理的幸运币。
            // 这里不支持内部开发版本的 SetAll 路径；只排除
            // 具有幸运币标签或经典卡号的实体，不能猜测最后一张未知牌就是幸运币。
            val knownCoins = pending!!.choiceContext!!.entityIds.stream()
                .filter(Predicate { id: Int? -> Companion.knownMulliganCoin(pending!!.before, id!!) }).toList()
            retained.removeAll(knownCoins)
            val reported = HashSet<Int>(chosen.entityIds)
            val validReport = reported.size == chosen.entityIds.size
                    && pending!!.choiceContext!!.entityIds.containsAll(reported)
            matches = validReport && retained == reported
        } else if (action is GameAction.Choose) {
            matches = action.entityIds == chosen.entityIds
        } else if (action is SelectHero) {
            matches = chosen.entityIds == listOf(action.entityId)
        } else return
        if (matches) observed(
            java.util.List.of<Evidence>(
                Evidence(
                    chosen, if (pending!!.action is Mulligan)
                        "matching choice id, owner and retained opening-hand entities"
                    else
                        "matching choice id, owner and selected entities"
                )
            ),
            "matching selection was observed, without input-causality attestation"
        )
    }

    private fun matchTurnExit(change: TagChanged) {
        val current = pending ?: return
        if (current.action !is EndTurn) return
        if (current.isTurnExit(change)) {
            observed(
                java.util.List.of<Evidence>(Evidence(change, "the requested turn entered MAIN_END")),
                "the requested turn exited its action phase; timer and other causes are not distinguished"
            )
        } else if (current.isGameEntity(change) && change.tag == "TURN" && change.value != current.plan.turn) {
            cancel("turn advanced without observing the requested turn's exit boundary")
        } else if (references(
                change.entity,
                pending!!.player
            ) && change.tag() == "CURRENT_PLAYER" && change.value() == "0"
        ) {
            cancel("local turn ownership changed without its exit boundary being observed")
        }
    }

    private fun matchConcede(change: TagChanged?) {
        if ((change!!.tag() != "PLAYSTATE") || (change.value() != "CONCEDED") || !AUTHORITATIVE_TAG!!.matcher(
                change.record().rawLine().trim()
            ).matches()
        ) return
        val localPlayerId: Int = integer(pending!!.player!!.tags.get("PLAYER_ID"))!!
        val current: EntitySnapshot? = player(latestFrame!!.snapshot, localPlayerId)
        if (current == null || current.id != pending!!.player!!.id) {
            cancel("local player binding changed before concession evidence arrived")
            return
        }
        val reference: EntityReference? = change.entity
        if (reference!!.entityId != null) {
            if (reference.entityId != current.id) return
        } else if (!uniquePlayerName(pending!!.before, pending!!.player, reference.name)
            || !uniquePlayerName(latestFrame!!.snapshot, current, reference.name)
        ) return
        observed(
            java.util.List.of<Evidence>(Evidence(change, "local player explicitly entered CONCEDED in PowerTaskList")),
            "the local player's concession was observed, without input-causality attestation"
        )
    }

    private fun observed(evidence: List<Evidence>, reason: String) {
        val multipleTargets = (confirmation!!.action as? PlayCard)?.targetEntityIds?.size?.let { it > 1 } == true
        confirmation = Confirmation(
            confirmation!!.actionId,
            confirmation!!.action,
            confirmation!!.beforeVersion,
            if (multipleTargets) StatusEnum.UNKNOWN else StatusEnum.OBSERVED,
            checkNotNull(pending).receipts() + evidence,
            if (multipleTargets) "出牌日志仅能关联首次目标，无法确认整条连续指向已完成" else reason
        )
        pending = null
    }

    private class Plan(
        choiceId: Int?,
        gameEntityId: Int?,
        turn: String?,
        reason: String?,
        val protocolSourceId: Int? = null
    ) {
        val choiceId: Int?
        val gameEntityId: Int?
        val turn: String?
        val reason: String?

        init {
            this.choiceId = choiceId
            this.gameEntityId = gameEntityId
            this.turn = turn
            this.reason = reason
        }

        companion object {
            fun unsupported(reason: String): Plan {
                return Plan(null, null, null, reason)
            }
        }

        fun choiceId() = choiceId
        fun gameEntityId() = gameEntityId
        fun turn() = turn
        fun reason() = reason
        override fun equals(other: Any?): Boolean =
            other is Plan && choiceId == other.choiceId && gameEntityId == other.gameEntityId && turn == other.turn && reason == other.reason && protocolSourceId == other.protocolSourceId

        override fun hashCode() = java.util.Objects.hash(choiceId, gameEntityId, turn, reason, protocolSourceId)
        override fun toString() =
            "Plan(choiceId=$choiceId, gameEntityId=$gameEntityId, turn=$turn, reason=$reason, protocolSourceId=$protocolSourceId)"
    }

    private class Pending(
        action: GameAction,
        before: GameSnapshot,
        player: EntitySnapshot,
        plan: Plan,
        fence: MutableMap<String, Long>,
        choiceContext: ChoicesOffered?,
        val acceptanceOnly: Boolean,
    ) {
        val action: GameAction
        val before: GameSnapshot
        val player: EntitySnapshot
        val plan: Plan
        val fence: MutableMap<String, Long>
        var deadline: Instant? = null
        var phaseDeadline: PhaseDeadline? = null
            private set
        var submission: OptionSent? = null
            private set
        var response: ActionResponse? = null
            private set
        private var settlementLimit: Instant? = null
        private var lastProgress: Instant? = null

        fun isGameEntity(change: TagChanged): Boolean =
            change.entity.entityId?.let { it == plan.gameEntityId } ?: (change.entity.name == "GameEntity")

        fun isTurnExit(change: TagChanged): Boolean =
            isGameEntity(change) && change.tag == "STEP" && change.value == "MAIN_END"

        fun matchesSubmission(sent: OptionSent): Boolean {
            if (submission != null || !LegalActions.hasCurrentOptions(before) ||
                sent.targetEntityId != (target(action) ?: 0)
            ) return false
            val option = before.options.options.singleOrNull { it.index == sent.optionIndex } ?: return false
            if (action is EndTurn) return option.type == "END_TURN" && sent.subOptionIndex == -1 && sent.position == 0
            val source = plan.protocolSourceId ?: return false
            if (option.entityId != source || option.error != "NONE") return false
            if (option.type != "POWER" && !(action is MoveMinion && option.type == "MOVE_MINION")) return false
            val branch = when (action) {
                is PlayCard -> action.choiceEntityId
                is UsePower -> action.abilityEntityId
                else -> null
            }
            if (branch == null) {
                if (sent.subOptionIndex != -1) return false
            } else if (option.subOptions.none { it.index == sent.subOptionIndex && it.entityId == branch }) return false
            val position = when (action) {
                is PlayCard -> action.position
                is MoveMinion -> action.position
                else -> null
            }
            return position == null || sent.position == position + 1
        }

        fun receipts(): List<Evidence> = buildList {
            submission?.let { add(Evidence(it, "客户端已提交匹配的动作选项")) }
            response?.let { add(Evidence(it, "GameState 已受理匹配动作")) }
        }

        fun submitted(sent: OptionSent, now: Instant) {
            submission = sent
            phaseDeadline = PhaseDeadline(now.plus(RESPONSE_TIMEOUT), "动作已提交，等待游戏受理超时")
        }

        fun accepted(event: ActionResponse, now: Instant) {
            response = event
            phaseDeadline = PhaseDeadline(now.plus(SYNC_TIMEOUT), "动作已受理，等待游戏状态同步超时")
        }

        fun progress(now: Instant) {
            if (lastProgress == now) return
            lastProgress = now
            val limit = settlementLimit ?: now.plus(MAX_SETTLEMENT).also { settlementLimit = it }
            val at = minOf(limit, now.plus(SETTLEMENT_IDLE))
            val subject = if (action is PlayCard) "出牌" else "动作"
            val reason = if (at == limit) "等待 ${MAX_SETTLEMENT.seconds} 秒仍未确认结果"
            else "连续 ${SETTLEMENT_IDLE.seconds} 秒未收到相关日志"
            phaseDeadline = PhaseDeadline(at, "结算超时，${subject}已受理，$reason")
        }

        val choiceContext: ChoicesOffered?
        val choiceDisplays: MutableMap<Int, ChoiceVisibilityChanged?> = HashMap<Int, ChoiceVisibilityChanged?>()
        var block: BlockStarted? = null
        var tradeObserved = false
        var forgeEvidence: Evidence? = null
        var blockDepth: Int = 0
        var blockTaskList: Int? = null
        val requestedPosition = if (!acceptanceOnly && before.gameType != "GT_BATTLEGROUNDS" && (action as? PlayCard)?.magneticTargetEntityId == null)
            (action as? PlayCard)?.position else null
        var placementOpen = requestedPosition != null
        var placementEntry: TagChanged? = null
        var placementPosition: TagChanged? = null
        val placementMatches: Boolean
            get() = requestedPosition == null || placementPosition?.value?.toIntOrNull() == requestedPosition + 1
        val placementEvidence: List<Evidence>
            get() = if (requestedPosition == null) emptyList() else listOf(
                Evidence(checkNotNull(placementEntry), "played source entered the board in the matching PLAY block"),
                Evidence(checkNotNull(placementPosition), "initial board position matches the requested placement")
            )

        init {
            this.action = action
            this.before = before
            this.player = player
            this.plan = plan
            this.fence = fence
            this.choiceContext = choiceContext
        }
    }

    companion object {
        private val RESPONSE_TIMEOUT = Duration.ofSeconds(3)
        private val SYNC_TIMEOUT = Duration.ofSeconds(5)
        val MAX_SETTLEMENT: Duration = Duration.ofSeconds(30)
        val SETTLEMENT_IDLE: Duration = Duration.ofSeconds(3)

        private val AUTHORITATIVE_TAG: Pattern? = Pattern.compile(
            "^(?:[DWEI] +[0-9:.]+ +)?PowerTaskList\\.DebugPrintPower\\(\\)\\s*-\\s*TAG_CHANGE(?:\\s.*)$"
        )

        /** 动作确认能力依赖模式；begin 再绑定具体日志上下文。 */
        fun supported(action: GameAction, gameType: String = ""): Boolean = when (action) {
            is SendEmote -> false
            is Buy, is Sell, is Refresh, is Freeze, is UpgradeTavern, is ActivateTavernButton,
            is MoveMinion, is SelectHero -> gameType == "GT_BATTLEGROUNDS"

            else -> true
        }

        private fun uniquePlayerName(state: GameSnapshot?, expected: EntitySnapshot?, name: String?): Boolean {
            if (name!!.isBlank() || name != expected!!.name) return false
            return state!!.entities.values.stream().filter(Predicate { entity: EntitySnapshot? ->
                val playerId: Int? =
                    if (entity!!.cardType == CardTypeEnum.PLAYER) integer(entity.tags.get("PLAYER_ID")) else null
                playerId != null && playerId > 0 && entity.name == name
            }).count() == 1L
        }

        private fun validChoice(choice: ChoiceSnapshot?, playerId: Int, selected: List<Int>): Boolean {
            return choice != null && choice.status == ChoiceStatusEnum.OFFERED && choice.playerId == playerId && selected.size >= choice.minChoices && selected.size <= choice.maxChoices && choice.offeredEntityIds
                .containsAll(selected)
        }

        private fun sameOffer(first: ChoicesOffered?, second: ChoicesOffered?): Boolean {
            return first != null && second != null && first.choiceId == second.choiceId && first.playerName() == second.playerName() && first.taskList == second.taskList
                    && first.source == second.source && first.entityIds == second.entityIds
                    && first.minChoices == second.minChoices && first.maxChoices == second.maxChoices && first.choiceType() == second.choiceType()
        }

        private fun contextMatches(
            context: ChoicesOffered?, choice: ChoiceSnapshot?,
            snapshot: GameSnapshot?, player: EntitySnapshot?
        ): Boolean {
            if (context == null || choice == null || context.choiceId != choice.id || (context.playerName() != player!!.name) || (integer(
                    player.tags.get("PLAYER_ID")
                ) != choice.playerId) || (context.entityIds != choice.offeredEntityIds) || context.minChoices != choice.minChoices || context.maxChoices != choice.maxChoices || (context.choiceType() != choice.metadata
                    .rawType) || (context.taskList != choice.metadata
                    .taskList) || context.source?.raw() != choice.metadata.rawSource
            ) return false
            val source = context.source
            if (source == null || Integer.valueOf(0) == source.entityId) return choice.sourceEntityId == null
            if (source.entityId != null) return source.entityId == choice.sourceEntityId
            val entity =
                if (choice.sourceEntityId == null) null else snapshot!!.entities.get(choice.sourceEntityId)
            return entity != null && !source.name.isBlank() && source.name == entity.name
        }

        private fun player(snapshot: GameSnapshot?, playerId: Int): EntitySnapshot? {
            if (playerId <= 0) return null
            val matches: MutableList<EntitySnapshot> = snapshot!!.entities.values.stream()
                .filter(Predicate { e: EntitySnapshot? -> e!!.cardType == CardTypeEnum.PLAYER && integer(e.tags.get("PLAYER_ID")) == playerId })
                .toList()
            return if (matches.size == 1) matches.first() else null
        }

        private fun integer(value: String?): Int? {
            return value?.toInt()
        }

        private fun combatEntity(entity: EntitySnapshot?): Boolean {
            return entity != null && entity.zone == ZoneEnum.PLAY &&
                    entity.cardType in setOf(CardTypeEnum.HERO, CardTypeEnum.MINION)
        }

        private fun knownMulliganCoin(snapshot: GameSnapshot?, entityId: Int): Boolean {
            val entity = snapshot!!.entities.get(entityId)
            return entity?.isCoin == true
        }

        private fun references(reference: EntityReference?, entity: EntitySnapshot?): Boolean {
            return reference!!.entityId == entity!!.id
                    || reference.entityId == null && !entity.name
                .isBlank() && reference.name == entity.name
        }

        private fun target(action: GameAction): Int? {
            return when (action) {
                is PlayCard -> action.targetEntityId
                is Attack -> action.targetId
                is UsePower -> action.targetEntityId
                is Buy -> action.entityId
                is Sell -> action.entityId
                else -> null
            }
        }

        private fun source(event: ProtocolEvent): String? {
            val source: String? = event!!.record().source
            return if (source.equals("Power", ignoreCase = true) || source.equals(
                    "Power.log",
                    ignoreCase = true
                )
            ) "Power" else null
        }

        private fun sameOrigin(first: StateVersion?, second: StateVersion?): Boolean {
            return first!!.sessionId == second!!.sessionId && first.epoch == second.epoch
        }
    }
}
