package club.xiaojiawei.hs.log

import club.xiaojiawei.hs.log.ProtocolEvent.OptionTarget
import java.util.function.IntPredicate
import club.xiaojiawei.hs.log.ProtocolEvent.OptionsStarted
import club.xiaojiawei.hs.log.ProtocolEvent.OptionsInvalidated
import club.xiaojiawei.hs.log.ProtocolEvent.OptionsOffered
import club.xiaojiawei.hs.log.ProtocolEvent.PlayerNamed
import java.util.LinkedHashMap
import club.xiaojiawei.hs.log.ProtocolEvent.ResetMarkerEnum
import club.xiaojiawei.hs.log.ProtocolEvent.TimelineResetObserved
import club.xiaojiawei.hs.log.ProtocolEvent.OptionSent
import club.xiaojiawei.hs.log.ProtocolEvent.TaskListEnded
import club.xiaojiawei.hs.log.ProtocolEvent.ChoiceDisplayEnum
import club.xiaojiawei.hs.log.ProtocolEvent.ChoiceVisibilityChanged
import club.xiaojiawei.hs.log.ProtocolEvent.GameCreated
import club.xiaojiawei.hs.log.ProtocolEvent.EntityKindEnum
import club.xiaojiawei.hs.log.ProtocolEvent.TagChanged
import club.xiaojiawei.hs.log.ProtocolEvent.EntityHidden
import club.xiaojiawei.hs.log.ProtocolEvent.BlockStarted
import club.xiaojiawei.hs.log.ProtocolEvent.BlockEnded
import club.xiaojiawei.hs.log.ProtocolEvent.EntityUpsert
import java.util.HashSet
import club.xiaojiawei.hs.log.ProtocolEvent.EntitiesChosen
import club.xiaojiawei.hs.log.ProtocolEvent.ChoicesOffered
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.io.BufferedReader
import java.lang.IllegalArgumentException
import java.util.ArrayList
import java.util.Objects
import java.util.Optional
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * 面向完整 Power.log 行的增量单消费者解析器。
 * 实体状态以 PowerTaskList.DebugPrintPower 为准。GameState 提供动作受理信号、交互选择及玩家名称等元数据。
 * 客户端任务边界与因果块分别发布；任务执行完成不伪造 BLOCK_END。
 * 待处理数据包由后续协议边界完成；磁盘读取器可显式暂定发布稳定尾部的 Options，保留包供后续追加。

 * @author 肖嘉威
 * @date 2026/10/24
 */
class PowerLogParser {
    private var pendingEntity: PendingEntity? = null
    private var damagePacket: DamagePacket? = null
    private var pendingChoice: PendingChoice? = null
    private val options = OptionsParser()
    private var optionsObserved = false
    private var expectedHistoryContinuation = false
    private var blockDepth = 0
    private var upstreamDepth = 0
    private var mulliganCreationOpen = false
    private var timelineResetPending = false
    private var timelineResetBlockOpen = false
    private var currentTaskList: Int? = null
    private var lastSequence: Long = -1
    private var lastRecord: LogRecord? = null
    private var finished = false
    private var awaitingAuthoritativeGame = true
    private val nextGamePlayers: MutableMap<Int, PlayerNamed> = LinkedHashMap<Int, PlayerNamed>()
    private var nextGameType: ProtocolEvent.GameTypeObserved? = null
    // GameState 的新局选择可早于权威 CREATE_GAME；只能带入明确标记的下一局。
    private var authoritativeCreationOpen = false
    private var collectingNextGameChoices = false
    private var nextGameChoicesInvalid = false
    private val nextGameChoices = mutableListOf<ProtocolEvent>()
    private var nextGameOptions: OptionsOffered? = null

    /** 实体、交互选择或动作选项仍阻塞决策时返回 true；磁盘暂定发布仅解除 Options 阻塞，原包仍保留。  */
    fun hasPendingPacket(): Boolean {
        return collectingNextGameChoices || pendingEntity != null || pendingChoice != null || damagePacket != null || options.awaitingDecisionBoundary()
    }

    /**
     * 后续仍可能发布事件的原始记录；调用方处理完整批次后可释放其他接收信息。
     */
    fun retainedEventRecords(): Set<LogRecord> = if (finished) emptySet() else buildSet {
        pendingEntity?.record?.let(::add)
        damagePacket?.record?.let(::add)
        pendingChoice?.record?.let(::add)
        options.header()?.let(::add)
        nextGameType?.record()?.let(::add)
        nextGamePlayers.values.forEach { add(it.record()) }
        nextGameChoices.forEach { add(it.record()) }
        nextGameOptions?.record?.let(::add)
    }

    /** 仅由磁盘读取器在确认完整行且文件尾部持续稳定后调用，不结束解析器。 */
    fun publishStableDiskOptions(): ParseResult {
        check(!finished) { "parser input has finished" }
        val events = mutableListOf<ProtocolEvent>()
        options.publishStableDiskTail(events)
        collectNextGameOptions(events)
        return ParseResult(events, emptyList())
    }

    /** 文件发生追加或变化时，先撤销此前暂定发布的动作列表。 */
    fun revokeStableDiskOptions(): ParseResult {
        check(!finished) { "parser input has finished" }
        val events = mutableListOf<ProtocolEvent>()
        options.revokeStableDiskTail(events)
        return ParseResult(events, emptyList())
    }

    fun pendingOptionsHeader(): Optional<LogRecord> {
        return Optional.ofNullable<LogRecord>(options.header())
    }

    /** 传输层已验证生产者身份及精确的头部字节范围；此操作不推进日志行序列。  */
    fun acceptOptionsManifest(header: LogRecord, manifest: OptionsManifest): ParseResult {
        check(!finished) { "parser input has finished" }
        val events = ArrayList<ProtocolEvent>()
        val diagnostics = ArrayList<ParseDiagnostic>()
        options.confirm(header, manifest, events, diagnostics)
        collectNextGameOptions(events)
        return ParseResult(events, diagnostics)
    }

    fun accept(record: LogRecord): ParseResult {
        if (!record.source.equals("Power", ignoreCase = true) && !record.source.equals(
                "Power.log",
                ignoreCase = true
            )
        ) {
            return ParseResult.Companion.empty()
        }
        val events = ArrayList<ProtocolEvent>()
        val diagnostics = ArrayList<ParseDiagnostic>()
        if (finished) {
            error(diagnostics, record, "PARSER_FINISHED", "reset the parser before starting another input session")
            return ParseResult(events, diagnostics)
        }
        if (record.sequence <= lastSequence) {
            error(
                diagnostics,
                record,
                "NON_MONOTONIC_SEQUENCE",
                "Power source sequence must increase; text is not a deduplication key"
            )
            return ParseResult(events, diagnostics)
        }
        lastSequence = record.sequence
        lastRecord = record
        val raw = record.rawLine.trim()
        val historyContinuation = expectedHistoryContinuation && raw.startsWith("History: {") && raw.endsWith("}")
        expectedHistoryContinuation = false
        if (historyContinuation || CLIENT_DIAGNOSTIC.matcher(raw).matches()) {
            options.flush(events, diagnostics)
            collectNextGameOptions(events)
            diagnostics.add(
                ParseDiagnostic(
                    record, ParseDiagnostic.SeverityEnum.WARNING, "CLIENT_DIAGNOSTIC",
                    "client presentation diagnostic; raw record retained"
                )
            )
            return ParseResult(events, diagnostics)
        }
        val envelope: Matcher = ENVELOPE.matcher(raw)
        if (!envelope.matches()) {
            if (!record.rawLine.isBlank()) {
                if (options.pending()) options.invalidate()
                error(diagnostics, record, "MALFORMED_ENVELOPE", "日志行缺少完整的方法前缀")
            }
            return ParseResult(events, diagnostics)
        }
        val method = envelope.group("receiver") + envelope.group("member").orEmpty()
        val content = envelope.group("content").trim()
        expectedHistoryContinuation = method == "GameState.ReconnectIfStuck" && content.endsWith("Cause:")
        try {
            val reset = detectTimelineReset(method, content)
            if (reset != null) {
                val authoritative = method == "PowerTaskList.DebugPrintPower"
                if (authoritative) flushEntity(events, diagnostics) else upstreamDepth = 0
                // 同一次回溯只清理一次旧包，延迟的 PowerTaskList 标记不能丢弃新时间线的选择和选项。
                if (!timelineResetPending) {
                    options.reset()
                    optionsObserved = false
                    pendingChoice = null
                    nextGameChoices.clear()
                    nextGameOptions = null
                    nextGameChoicesInvalid = false
                    collectingNextGameChoices = false
                }
                timelineResetPending = true
                if (authoritative && reset == ResetMarkerEnum.GAME_RESET_BLOCK) {
                    blockDepth = 0
                    timelineResetBlockOpen = true
                }
                events.add(TimelineResetObserved(record, reset, authoritative))
                if (reset == ResetMarkerEnum.RESET_GAME) return ParseResult(events, diagnostics)
            }
            if (method != "GameState.DebugPrintOptions") {
                options.flush(events, diagnostics)
                collectNextGameOptions(events)
            }
            if ((method == "GameState.DebugPrintPower" || method == "GameState.DebugPrintPowerList") && optionsObserved) {
                nextGameOptions = null
                events.add(OptionsInvalidated(record, "upstream game state advanced", OptionsInvalidated.CauseEnum.UPSTREAM_STATE_ADVANCED))
                optionsObserved = false
            }
            when (method) {
                "GameState.DebugPrintOptions" -> {
                    flushChoice(events, diagnostics)
                    options.accept(record, content, events, diagnostics)
                    collectNextGameOptions(events)
                    optionsObserved = true
                }

                "GameState.SendOption" -> {
                    nextGameOptions = null
                    val sub = requiredField(content, "selectedSubOption").toInt()
                    require(sub >= -1) { "invalid selected sub-option" }
                    events.add(
                        OptionSent(
                            record, requiredIntField(content, "selectedOption"), sub,
                            requiredIntField(content, "selectedTarget"), requiredIntField(content, "selectedPosition")
                        )
                    )
                    optionsObserved = false
                }

                "GameState.DebugPrintPower" -> {
                    try {
                        gameStateResponse(record, content)?.let(events::add)
                    } catch (invalid: IllegalArgumentException) {
                        diagnostics += ParseDiagnostic(
                            record, ParseDiagnostic.SeverityEnum.WARNING, "INVALID_ACTION_RESPONSE",
                            invalid.message.orEmpty()
                        )
                    }
                    // GameState 会在 PowerTaskList 开始同一对局之前输出启动元数据，
                    // 这些元数据不能应用到前一个纪元。
                    if (content == "CREATE_GAME" || content.startsWith("CREATE_GAME ")) {
                        // 兼容紧随权威创建的同局重复打印，不把它当成另一个新局。
                        if (authoritativeCreationOpen) return ParseResult(events, diagnostics)
                        nextGamePlayers.clear()
                        nextGameOptions = null
                        nextGameType = null
                        pendingChoice = null
                        nextGameChoices.clear()
                        nextGameChoicesInvalid = false
                        collectingNextGameChoices = true
                        awaitingAuthoritativeGame = true
                    }
                }

                "PowerTaskList.DebugPrintPower" -> {
                    parsePower(record, content, events, diagnostics)
                    flushChoice(events, diagnostics)
                }

                "GameState.DebugPrintEntityChoices", "GameState.DebugPrintEntitiesChosen" -> {
                    parseChoice(record, method, content, events, diagnostics)
                    // 选择结果声明了确切数量，收齐后即可发布；候选包的 CountMax 只是可选上限。
                    val choice = pendingChoice
                    if (choice != null && choice.chosenCount == choice.entities.size) flushChoice(events, diagnostics)
                }

                "PowerTaskList.DebugDump" -> {
                    if (content.startsWith("ID=")) {
                        val taskList = requiredIntField(content, "ID")
                        // 下一任务的头部不能继续上一任务的实体包。
                        flushEntity(events, diagnostics)
                        currentTaskList = taskList
                        events.add(ProtocolEvent.TaskListStarted(record, taskList))
                    }
                    // Block Start/End=(null) 表示本任务没有相应因果边界，不生成块事件。
                }

                "PowerProcessor.EndCurrentTaskList" -> {
                    val taskList = requiredIntField(content, "m_currentTaskList")
                    if (currentTaskList == taskList) {
                        flushEntity(events, diagnostics)
                        currentTaskList = null
                    }
                    flushChoice(events, diagnostics)
                    events.add(TaskListEnded(record, taskList))
                }

                "ChoiceCardMgr.WaitThenShowChoices", "ChoiceCardMgr.WaitThenHideChoicesFromPacket" -> {
                    flushChoice(events, diagnostics)
                    val showing = method == "ChoiceCardMgr.WaitThenShowChoices"
                    val display: Matcher = (if (showing) SHOW_CHOICE else HIDE_CHOICE).matcher(content)
                    require(display.matches()) { "unsupported choice display record" }
                    val state = if (!showing)
                        (if (display.group(2) == "END WAIT") ChoiceDisplayEnum.HIDDEN else ChoiceDisplayEnum.HIDING)
                    else
                        if (display.group(2) == "BEGIN") ChoiceDisplayEnum.SHOWN else ChoiceDisplayEnum.WAITING
                    val taskList: Int? = if (state == ChoiceDisplayEnum.WAITING) nonnegativeInt(display.group(3)) else null
                    publishChoice(ChoiceVisibilityChanged(record, nonnegativeInt(display.group(1)), state, taskList), events)
                }

                "GameState.DebugPrintGame" -> {
                    flushChoice(events, diagnostics)
                    field(content, "GameType")?.let { type ->
                        val observed = ProtocolEvent.GameTypeObserved(record, type)
                        if (awaitingAuthoritativeGame) nextGameType = observed else events.add(observed)
                    }
                    val name: Matcher = PLAYER_NAME.matcher(content)
                    if (name.matches()) {
                        val player = PlayerNamed(record, positiveInt(name.group(1)), name.group(2))
                        if (awaitingAuthoritativeGame) nextGamePlayers.put(player.playerId, player)
                        else events.add(player)
                    }
                }

                else -> {
                    if (envelope.group("context").isNotEmpty()) {
                        diagnostics.add(ParseDiagnostic(record, ParseDiagnostic.SeverityEnum.WARNING,
                            "CLIENT_DIAGNOSTIC", "客户端实例诊断；保留原始记录"))
                    }
                    if (method.startsWith("ChoiceCardMgr.") || method.startsWith("GameState.")) {
                        flushChoice(events, diagnostics)
                    }
                }
            }
        } catch (ex: IllegalArgumentException) {
            error(diagnostics, record, "MALFORMED_RECORD", ex.message)
            if (method == "PowerTaskList.DebugPrintPower" && content.startsWith("tag=")) {
                if (pendingEntity != null) pendingEntity!!.invalid =
                    true
            }
            if (method == "GameState.DebugPrintEntityChoices" || method == "GameState.DebugPrintEntitiesChosen") {
                if (pendingChoice != null) pendingChoice!!.invalid =
                    true
            }
        }
        return ParseResult(events, diagnostics)
    }

    /** 有限回放的结束边界；对不完整数据包报告诊断并丢弃，不提交状态。  */
    fun finish(): ParseResult {
        if (finished) return ParseResult.Companion.empty()
        finished = true
        val diagnostics = ArrayList<ParseDiagnostic>()
        damagePacket?.let {
            error(diagnostics, it.record, "TRUNCATED_DAMAGE_PACKET", "伤害记录缺少受击实体")
            damagePacket = null
        }
        if (pendingEntity != null) {
            error(
                diagnostics,
                pendingEntity!!.record,
                "TRUNCATED_ENTITY",
                "entity packet has no following protocol boundary"
            )
            pendingEntity = null
        }
        if (pendingChoice != null) {
            error(
                diagnostics,
                pendingChoice!!.record,
                "TRUNCATED_CHOICE",
                "choice packet has no following protocol boundary"
            )
            pendingChoice = null
        }
        if (options.pending()) {
            error(
                diagnostics,
                options.header(),
                "TRUNCATED_OPTIONS",
                "options packet has no following protocol boundary"
            )
            options.reset()
        }
        if (blockDepth > 0) {
            diagnostics.add(ParseDiagnostic(lastRecord, ParseDiagnostic.SeverityEnum.WARNING,
                "UNCLOSED_BLOCKS", "仍有 $blockDepth 个因果块未打印结束；保留追踪信息"))
        }
        return ParseResult(emptyList(), diagnostics)
    }

    /** 新文件或会话必须显式重置序列及全部解析上下文。  */
    fun reset() {
        damagePacket = null
        pendingEntity = null
        pendingChoice = null
        options.reset()
        optionsObserved = false
        expectedHistoryContinuation = false
        upstreamDepth = 0
        blockDepth = 0
        mulliganCreationOpen = false
        timelineResetPending = false
        timelineResetBlockOpen = false
        currentTaskList = null
        lastSequence = -1
        lastRecord = null
        finished = false
        awaitingAuthoritativeGame = true
        nextGamePlayers.clear()
        nextGameOptions = null
        nextGameType = null
        nextGameChoices.clear()
        nextGameChoicesInvalid = false
        collectingNextGameChoices = false
        authoritativeCreationOpen = false
    }

    private fun collectNextGameOptions(events: MutableList<ProtocolEvent>) {
        if (!collectingNextGameChoices) return
        for (event in events) {
            when (event) {
                is OptionsStarted -> nextGameOptions = null
                is OptionsOffered -> nextGameOptions = event
                else -> Unit
            }
        }
        events.removeAll { it is OptionsStarted || it is OptionsOffered }
    }

    private fun parseBlockStart(record: LogRecord, content: String): BlockStarted {
        val type: String = requiredField(content, "BlockType")
        val entityStart = content.indexOf(" Entity=")
        val entityEnd = content.indexOf(" EffectCardId=", entityStart)
        require(!(entityStart < 0 || entityEnd < 0)) { "block source is missing" }
        val source: EntityReference = reference(content.substring(entityStart + 8, entityEnd))
        var target: EntityReference? = null
        val targetStart = content.indexOf(" Target=", entityEnd)
        if (targetStart >= 0) {
            var targetEnd = content.indexOf(" SubOption=", targetStart)
            if (targetEnd < 0) targetEnd = content.indexOf(" TriggerKeyword=", targetStart)
            target = reference(content.substring(targetStart + 8, if (targetEnd < 0) content.length else targetEnd))
        }
        return BlockStarted(
            record,
            type,
            source,
            target,
            field(content, "TriggerKeyword"),
            field(content, "SubOption")?.toIntOrNull()
        )
    }

    private fun gameStateResponse(record: LogRecord, content: String): ProtocolEvent.ActionResponse? {
        when {
            content == "CREATE_GAME" || content.startsWith("CREATE_GAME ") -> upstreamDepth = 0
            content == "BLOCK_END" || content == "Block End=(null)" -> upstreamDepth =
                (upstreamDepth - 1).coerceAtLeast(0)

            content == "Block Start=(null)" -> upstreamDepth++
            content.startsWith("BLOCK_START ") -> {
                val topLevel = upstreamDepth++ == 0
                if (field(content, "BlockType") in ACTION_BLOCKS) {
                    return ProtocolEvent.ActionResponse(parseBlockStart(record, content), topLevel)
                }
            }

            content.startsWith("TAG_CHANGE") && content.endsWith("tag=STEP value=MAIN_END") -> {
                val tag = TAG_CHANGE.matcher(content)
                if (tag.matches()) {
                    return ProtocolEvent.ActionResponse(
                        TagChanged(record, reference(tag.group(1)), tag.group(2), tag.group(3)), upstreamDepth == 0
                    )
                }
            }
        }
        return null
    }

    private fun parsePower(
        record: LogRecord, content: String, events: MutableList<ProtocolEvent>,
        diagnostics: MutableList<ParseDiagnostic>
    ) {
        if (content != "CREATE_GAME" && !content.startsWith("CREATE_GAME ")) authoritativeCreationOpen = false
        val damage = damagePacket
        if (damage != null) {
            damagePacket = null
            val prefix = "Info[${damage.index}] = "
            if (content.startsWith(prefix)) {
                events += ProtocolEvent.DamageObserved(record, reference(content.removePrefix(prefix)), damage.amount)
                if (++damage.index < damage.count) damagePacket = damage
                return
            }
            error(diagnostics, record, "INCOMPLETE_DAMAGE_PACKET", "伤害记录缺少受击实体")
        }
        if (content.startsWith("META_DATA - Meta=DAMAGE ")) {
            flushEntity(events, diagnostics)
            val amount = requireNotNull(field(content, "Data")?.toIntOrNull()?.takeIf { it >= 0 })
            val count = requireNotNull(field(content, "InfoCount")?.toIntOrNull()?.takeIf { it in 0..MAX_PACKET_ENTRIES })
            if (count > 0) damagePacket = DamagePacket(record, amount, count)
            return
        }
        if (content.startsWith("tag=")) {
            val tag: Matcher = CREATION_TAG.matcher(content)
            require(tag.matches()) { "invalid creation tag" }
            if (pendingEntity == null) {
                error(diagnostics, record, "ORPHAN_CREATION_TAG", "creation tag has no entity header")
            } else {
                require(
                    !(pendingEntity!!.tags.size >= MAX_PACKET_ENTRIES && !pendingEntity!!.tags.containsKey(
                        tag.group(1)
                    ))
                ) { "entity packet exceeds entry limit" }
                pendingEntity!!.tags.put(
                    tag.group(1),
                    tag.group(2)
                )
            }
            return
        }
        if (content == "CREATE_GAME" || content.startsWith("CREATE_GAME ")) {
            if (collectingNextGameChoices) flushChoice(events, diagnostics)
            if (pendingEntity != null || pendingChoice != null || blockDepth != 0) {
                diagnostics.add(
                    ParseDiagnostic(
                        record, ParseDiagnostic.SeverityEnum.WARNING,
                        "RESET_WITH_PENDING_CONTEXT", "CREATE_GAME discarded an unfinished previous context"
                    )
                )
            }
            pendingEntity = null
            pendingChoice = null
            blockDepth = 0
            mulliganCreationOpen = false
            timelineResetPending = false
            timelineResetBlockOpen = false
            authoritativeCreationOpen = !collectingNextGameChoices
            events.add(GameCreated(record, currentTaskList))
            nextGameOptions?.let(events::add)
            nextGameOptions = null
            nextGameType?.let(events::add)
            nextGameType = null
            events.addAll(nextGamePlayers.values)
            if (!nextGameChoicesInvalid) events.addAll(nextGameChoices)
            nextGameChoices.clear()
            nextGameChoicesInvalid = false
            collectingNextGameChoices = false
            nextGamePlayers.clear()
            awaitingAuthoritativeGame = false
            return
        }
        flushEntity(events, diagnostics)
        val pattern = when {
            content.startsWith("TAG_CHANGE") -> TAG_CHANGE
            content.startsWith("FULL_ENTITY") || content.startsWith("SHOW_ENTITY") ||
                    content.startsWith("CHANGE_ENTITY") -> ENTITY_PACKET
            content.startsWith("GameEntity") -> GAME_ENTITY
            content.startsWith("Player") -> PLAYER_ENTITY
            else -> null
        }
        val match = pattern?.matcher(content)
        if (match != null && match.matches()) {
            when (pattern) {
                TAG_CHANGE -> events.add(TagChanged(record, reference(match.group(1)), match.group(2), match.group(3)))
                ENTITY_PACKET -> parseEntityHeader(record, match)
                GAME_ENTITY -> pendingEntity = PendingEntity(
                    record, positiveInt(match.group(1)), EntityKindEnum.GAME, null, "GameEntity", null
                )
                PLAYER_ENTITY -> {
                    val playerId = positiveInt(match.group(2))
                    pendingEntity = PendingEntity(record, positiveInt(match.group(1)), EntityKindEnum.PLAYER, null, "", playerId)
                    pendingEntity!!.tags["PLAYER_ID"] = playerId.toString()
                }
            }
        } else if (content.startsWith("HIDE_ENTITY")) {
            val body = content.substring("HIDE_ENTITY".length).replaceFirst(HIDE_ENTITY_SEPARATOR, "")
            val zoneIndex = body.lastIndexOf(" tag=")
            var raw = (if (zoneIndex >= 0) body.substring(0, zoneIndex) else body).trim()
            if (raw.startsWith("Entity=")) raw = raw.substring("Entity=".length)
            val zone: String? = if ("ZONE" == field(body, "tag")) field(body, "value") else null
            events.add(EntityHidden(record, reference(raw), zone))
        } else if (content == "Block Start=(null)") {
            blockDepth++
            events.add(BlockStarted(record, "UNKNOWN", EntityReference(null, "", "(null)"), null, null))
        } else if (content.startsWith("BLOCK_START")) {
            events.add(parseBlockStart(record, content))
            blockDepth++
        } else if (content == "BLOCK_END" || content == "Block End=(null)") {
            if (blockDepth == 0 && mulliganCreationOpen) {
                mulliganCreationOpen = false
            } else if (blockDepth == 0) {
                error(diagnostics, record, "UNMATCHED_BLOCK_END", "BLOCK_END has no matching start")
            } else {
                blockDepth--
                events.add(BlockEnded(record))
                if (blockDepth == 0 && timelineResetBlockOpen) {
                    timelineResetPending = false
                    timelineResetBlockOpen = false
                }
            }
        } else if (!content.isBlank()) {
            val severity = if (content.startsWith("TAG_CHANGE") || content.startsWith("FULL_ENTITY")
                || content.startsWith("SHOW_ENTITY") || content.startsWith("CHANGE_ENTITY")
                || content.startsWith("GameEntity") || content.startsWith("Player ")
            ) ParseDiagnostic.SeverityEnum.ERROR else ParseDiagnostic.SeverityEnum.WARNING
            diagnostics.add(ParseDiagnostic(record, severity, "UNSUPPORTED_POWER_RECORD", content))
        }
    }

    private data class DamagePacket(val record: LogRecord, val amount: Int, val count: Int, var index: Int = 0)

    private fun parseEntityHeader(record: LogRecord, match: Matcher) {
        val type = match.group(1)
        val operation = match.group(2)
        val body = match.group(3)
        val cardId: String? = field(body, "CardID")
        requireNotNull(cardId) { "entity packet is missing CardID" }
        val kind = when (type) {
            "SHOW_ENTITY" -> EntityKindEnum.SHOW
            "CHANGE_ENTITY" -> EntityKindEnum.CHANGE
            else -> if (operation == "Creating") EntityKindEnum.CREATE else EntityKindEnum.UPDATE
        }
        if (operation == "Creating") {
            require(type == "FULL_ENTITY") { "only FULL_ENTITY may create an entity" }
            pendingEntity = PendingEntity(record, positiveInt(requiredField(body, "ID")), kind, cardId, "", null)
        } else {
            val end = body.lastIndexOf(" CardID=")
            require(end >= 0) { "updated entity descriptor is missing" }
            var descriptor = body.substring(0, end).trim()
            if (descriptor.startsWith("Entity=")) descriptor = descriptor.substring("Entity=".length)
            val ref: EntityReference = reference(descriptor)
            require(0 != ref.entityId) { "updated entity must have a positive id" }
            // 玩家的 FULL_ENTITY 更新可能只输出显示名称；ENTITY_ID 创建标签
            // 才是权威实体标识，必须等待完整数据包后再解析。
            pendingEntity = PendingEntity(record, ref.entityId, kind, cardId, ref.name, null)
            copyDescriptorTag(descriptor, "zone", "ZONE")
            copyDescriptorTag(descriptor, "zonePos", "ZONE_POSITION")
            copyDescriptorTag(descriptor, "player", "CONTROLLER")
        }
    }

    private fun copyDescriptorTag(descriptor: String, field: String, tag: String) {
        val value: String? = field(descriptor, field)
        if (value != null && !value.isEmpty()) pendingEntity!!.descriptorTags.put(
            tag,
            value
        )
    }

    private fun flushEntity(events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        val entity = pendingEntity
        pendingEntity = null
        if (entity == null) return
        if (entity.invalid) {
            error(
                diagnostics,
                entity.record,
                "INVALID_ENTITY_PACKET",
                "entity packet contains malformed tags and was discarded"
            )
        } else {
            try {
                val taggedId: Int? =
                    if (entity.tags.containsKey("ENTITY_ID")) Companion.positiveInt(entity.tags.get("ENTITY_ID")!!) else null
                require(!(entity.id != null && taggedId != null && (entity.id != taggedId))) { "entity header and ENTITY_ID tag disagree" }
                val id = if (entity.id != null) entity.id else taggedId
                requireNotNull(id) { "named entity update has no ENTITY_ID tag" }
                // 从换牌阶段开始打印的 CREATE_GAME 省略了初始化块的起点。
                if (entity.kind == EntityKindEnum.GAME && entity.tags["STEP"] == "BEGIN_MULLIGAN") {
                    mulliganCreationOpen = true
                }
                var playerId = entity.playerId
                if ("PLAYER" == entity.tags.get("CARDTYPE") && entity.tags.containsKey("PLAYER_ID")) {
                    val taggedPlayer: Int =
                        Companion.positiveInt(entity.tags.get("PLAYER_ID")!!)
                    require(!(playerId != null && playerId != taggedPlayer)) { "player header and PLAYER_ID tag disagree" }
                    playerId = taggedPlayer
                }
                events.add(
                    EntityUpsert(
                        entity.record,
                        id,
                        entity.kind,
                        entity.cardId,
                        entity.name,
                        playerId,
                        entity.tags,
                        entity.descriptorTags
                    )
                )
            } catch (invalid: IllegalArgumentException) {
                error(diagnostics, entity.record, "INVALID_ENTITY_PACKET", invalid.message)
            }
        }
    }

    private fun parseChoice(
        record: LogRecord, method: String, content: String, events: MutableList<ProtocolEvent>,
        diagnostics: MutableList<ParseDiagnostic>
    ) {
        if (content.startsWith("id=")) {
            flushChoice(events, diagnostics)
            if (method == "GameState.DebugPrintEntityChoices") {
                val header: Matcher = CHOICE_HEADER.matcher(content)
                require(header.matches()) { "choice header requires id, player, task list, type and count bounds" }
                val min: Int = nonnegativeInt(header.group(5))
                val max: Int = nonnegativeInt(header.group(6))
                require(min <= max) { "choice minimum exceeds maximum" }
                pendingChoice = PendingChoice(
                    record, nonnegativeInt(header.group(1)), header.group(2),
                    if (header.group(3).isEmpty()) null else nonnegativeInt(header.group(3)),
                    header.group(4), min, max, null
                )
            } else {
                val header: Matcher = CHOSEN_HEADER.matcher(content)
                require(header.matches()) { "chosen header requires id, player and entity count" }
                pendingChoice = PendingChoice(
                    record, nonnegativeInt(header.group(1)), header.group(2),
                    null, null, 0, 0, nonnegativeInt(header.group(3))
                )
            }
            return
        }
        if (pendingChoice == null) {
            error(diagnostics, record, "ORPHAN_CHOICE_LINE", "choice line has no header")
            return
        }
        if ((pendingChoice!!.chosenCount != null) != (method == "GameState.DebugPrintEntitiesChosen")) {
            pendingChoice!!.invalid =
                true
            throw IllegalArgumentException("choice line belongs to a different packet type")
        }
        if (content.startsWith("Source=")) {
            require(
                !(pendingChoice!!.chosenCount != null || pendingChoice!!.source != null)
            ) { "unexpected or duplicate choice source" }
            pendingChoice!!.source =
                reference(content.substring("Source=".length))
            return
        }
        val candidate: Matcher = CHOICE_ENTITY.matcher(content)
        require(candidate.matches()) { "unsupported choice line" }
        val index: Int = nonnegativeInt(candidate.group(1))
        val ref: EntityReference = reference(candidate.group(2))
        val entityId = ref.entityId
        require(!(entityId == null || entityId == 0)) { "choice candidate must contain a positive entity id" }
        require(pendingChoice!!.entities.size < MAX_PACKET_ENTRIES) { "choice packet exceeds entry limit" }
        require(
            pendingChoice!!.entities.putIfAbsent(
                index,
                entityId
            ) == null
        ) { "duplicate choice candidate index" }
    }

    private fun flushChoice(events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        val choice = pendingChoice
        pendingChoice = null
        if (choice == null) return
        var expectedIndex = 0
        for (index in choice.entities.keys) {
            if (index != expectedIndex++) choice.invalid = true
        }
        val ids = java.util.List.copyOf(choice.entities.values)
        choice.invalid = choice.invalid or (HashSet<Int>(ids).size != ids.size)
        if (choice.chosenCount != null) {
            choice.invalid = choice.invalid or (ids.size != choice.chosenCount)
        } else {
            choice.invalid = choice.invalid or (ids.size < choice.max)
        }
        if (choice.invalid) {
            error(
                diagnostics,
                choice.record,
                "INVALID_CHOICE_PACKET",
                "choice has malformed, missing or duplicate candidate records"
            )
        } else if (choice.chosenCount != null) {
            publishChoice(EntitiesChosen(choice.record, choice.id, choice.playerName, ids), events)
        } else {
            publishChoice(
                ChoicesOffered(
                    choice.record, choice.id, choice.playerName, choice.taskList,
                    choice.source, ids, choice.min, choice.max, requireNotNull(choice.type)
                ), events
            )
        }
    }

    /** 不向旧纪元发送下一局的选择；溢出时丢弃整个前置集合，避免保留半包。 */
    private fun publishChoice(event: ProtocolEvent, events: MutableList<ProtocolEvent>) {
        if (!collectingNextGameChoices) {
            events.add(event)
            return
        }
        if (nextGameChoicesInvalid) return
        if (nextGameChoices.size >= 64) {
            nextGameChoices.clear()
            nextGameChoicesInvalid = true
            throw IllegalArgumentException("新局前置选择事件超过数量限制")
        }
        nextGameChoices.add(event)
    }
    private class PendingEntity(
        record: LogRecord,
        id: Int?,
        kind: EntityKindEnum,
        cardId: String?,
        name: String?,
        playerId: Int?
    ) {
        val record: LogRecord
        val id: Int?
        val kind: EntityKindEnum
        val cardId: String?
        val name: String?
        val playerId: Int?
        val tags: MutableMap<String, String> = LinkedHashMap()
        val descriptorTags: MutableMap<String, String> = LinkedHashMap()
        var invalid: Boolean = false

        init {
            this.record = record
            this.id = id
            this.kind = kind
            this.cardId = cardId
            this.name = name
            this.playerId = playerId
        }
    }

    private class PendingChoice(
        record: LogRecord, id: Int, playerName: String, taskList: Int?, type: String?,
        min: Int, max: Int, chosenCount: Int?
    ) {
        val record: LogRecord
        val id: Int
        val playerName: String
        val taskList: Int?
        val type: String?
        val min: Int
        val max: Int
        val chosenCount: Int?
        val entities: MutableMap<Int, Int> = TreeMap()
        var source: EntityReference? = null
        var invalid: Boolean = false

        init {
            this.record = record
            this.id = id
            this.playerName = playerName
            this.taskList = taskList
            this.type = type
            this.min = min
            this.max = max
            this.chosenCount = chosenCount
        }
    }

    companion object {
        private val ACTION_BLOCKS = setOf("ATTACK", "PLAY", "POWER", "DECK_ACTION", "MOVE_MINION")
        private val RESET_GAME = Pattern.compile("^RESET_GAME(?:\\s.*)?$")
        private val RESET_BLOCK = Pattern.compile("^BLOCK_START\\s+BlockType=GAME_RESET(?=\\s|$).*$")

        /** 只识别显式协议边界，不把卡牌的 REWIND 标签当作时间线重置。 */
        private fun detectTimelineReset(method: String, content: String): ResetMarkerEnum? {
            if (method != "GameState.DebugPrintPower" && method != "PowerTaskList.DebugPrintPower") return null
            return when {
                content.startsWith("RESET_GAME") && RESET_GAME.matcher(content).matches() -> ResetMarkerEnum.RESET_GAME
                content.startsWith("BLOCK_START") && RESET_BLOCK.matcher(content).matches() -> ResetMarkerEnum.GAME_RESET_BLOCK
                else -> null
            }
        }

        // Unity 实例日志可在接收者与方法之间插入上下文和运行时类型。
        // 统一提取方法名，协议分派不依赖具体控制器名称。
        private val ENVELOPE: Pattern = Pattern.compile(
            """^(?:[DWEI] +[0-9:.]+ +)?(?<receiver>[\w.]+)(?<context>(?: +\[[^\[\]\r\n]+])?(?: +\([\w.]+\))?)(?<member>\.\w+)?\(\)\s*-\s*(?<content>.*)$"""
        )
        private val CLIENT_DIAGNOSTIC: Pattern = Pattern.compile(
            ("^(?:[DWEI] +[0-9:.]+ +)?(?:HistoryManager\\.[\\w]+(?:\\(\\))?:.*"
                    + "|ChoiceCardMgr\\.(?:DoesLocalChoiceMatchPacket|WaitThenHideChoicesFromPacket)\\(\\):.*"
                    + "|SubSpellController +\\(SubSpellController\\)\\.OnSubSpellLoaded\\(\\):.*)$")
        )
        private val TAG_CHANGE: Pattern = Pattern.compile(
            "^TAG_CHANGE\\s+Entity=(.+?)\\s+tag=(\\S+)\\s+value=(\\S+)(?:\\s.*)?$"
        )
        private val CREATION_TAG: Pattern = Pattern.compile("^tag=(\\S+)\\s+value=(\\S+)(?:\\s.*)?$")
        private val GAME_ENTITY: Pattern = Pattern.compile("^GameEntity\\s+EntityID=(\\d+)(?:\\s.*)?$")
        private val PLAYER_ENTITY: Pattern = Pattern.compile(
            "^Player\\s+EntityID=(\\d+)\\s+PlayerID=(\\d+)(?:\\s.*)?$"
        )
        private val ENTITY_PACKET: Pattern = Pattern.compile(
            "^(FULL_ENTITY|SHOW_ENTITY|CHANGE_ENTITY)\\s*-\\s*(Creating|Updating)\\s+(.+)$"
        )
        private val CHOICE_HEADER: Pattern = Pattern.compile(
            "^id=(\\d+)\\s+Player=(.+?)\\s+TaskList=(\\d*)\\s+ChoiceType=(\\S+)\\s+CountMin=(\\d+)\\s+CountMax=(\\d+)(?:\\s.*)?$"
        )
        private val CHOSEN_HEADER: Pattern = Pattern.compile(
            "^id=(\\d+)\\s+Player=(.+?)\\s+EntitiesCount=(\\d+)(?:\\s.*)?$"
        )
        private val CHOICE_ENTITY: Pattern = Pattern.compile("^Entities\\[(\\d+)]\\s*=\\s*(.+)$")
        private val SHOW_CHOICE: Pattern = Pattern.compile("^id=(\\d+) (BEGIN|WAIT for taskList (\\d+))$")
        private val HIDE_CHOICE: Pattern = Pattern.compile("^id=(\\d+) (END WAIT|BEGIN WAIT for EntityChoice)$")
        private val PLAYER_NAME: Pattern = Pattern.compile(".*PlayerID=(\\d+),\\s*PlayerName=(.+)$")
        private val DESCRIPTOR_ID: Pattern = Pattern.compile("(?:^|[\\s\\[])id=(\\d+)(?=\\s|])")
        private val NUMERIC_ID = Pattern.compile("\\d+")
        private val HIDE_ENTITY_SEPARATOR = Regex("^\\s*-\\s*")
        private val fieldPatterns = ConcurrentHashMap<String, Pattern>()
        private const val MAX_PACKET_ENTRIES = 16384

        fun reference(text: String): EntityReference {
            val original = text.trim()
            var raw = original
            if (raw.startsWith("UNKNOWN ENTITY ")) raw = raw.substring("UNKNOWN ENTITY ".length).trim()
            require(!raw.isEmpty()) { "empty entity reference" }
            if (isNumericId(raw)) return EntityReference(nonnegativeInt(raw), "", original)
            if (raw.startsWith("[")) {
                require(raw.endsWith("]")) { "unclosed entity descriptor" }
                val id: Matcher = DESCRIPTOR_ID.matcher(raw)
                var result: Int? = null
                var idStart = -1
                while (id.find()) {
                    result = positiveInt(id.group(1))
                    idStart = id.start()
                }
                requireNotNull(result) { "entity descriptor has no id" }
                var name = ""
                val prefixLength = if (raw.startsWith("[entityName=")) 12 else if (raw.startsWith("[name=")) 6 else 0
                if (prefixLength > 0) name = raw.substring(prefixLength, idStart).trim()
                return EntityReference(result, name, original)
            }
            return EntityReference(null, raw, original)
        }

        private fun isNumericId(text: String): Boolean {
            for (char in text) {
                if (char !in '0'..'9') {
                    // 非 ASCII 字符沿用当前平台的正则数字规则。
                    return char.code > 127 && NUMERIC_ID.matcher(text).matches()
                }
            }
            return true
        }

        private fun field(text: String, key: String): String? {
            val pattern = fieldPatterns.computeIfAbsent(key) {
                Pattern.compile("(?:^|\\s)" + Pattern.quote(it) + "=([^\\s\\]]*)")
            }
            val matcher = pattern.matcher(text)
            var result: String? = null
            while (matcher.find()) result = matcher.group(1)
            return result
        }

        private fun requiredField(text: String, key: String): String {
            val result: String? = field(text, key)
            require(!(result == null || result.isEmpty())) { "missing field " + key }
            return result
        }

        private fun requiredIntField(text: String, key: String): Int {
            return nonnegativeInt(requiredField(text, key))
        }

        private fun nonnegativeInt(value: String): Int {
            val result = value.toInt()
            require(result >= 0) { "negative integer " + value }
            return result
        }

        private fun positiveInt(value: String): Int {
            val result: Int = nonnegativeInt(value)
            require(result != 0) { "entity/player id must be positive" }
            return result
        }

        private fun error(
            diagnostics: MutableList<ParseDiagnostic>,
            record: LogRecord?,
            code: String,
            message: String?
        ) {
            diagnostics.add(ParseDiagnostic(record, ParseDiagnostic.SeverityEnum.ERROR, code, message ?: "invalid protocol record"))
        }
    }
}
