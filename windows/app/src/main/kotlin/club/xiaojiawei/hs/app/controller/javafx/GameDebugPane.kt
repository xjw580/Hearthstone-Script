package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.runtime.Observation
import javafx.collections.ListChangeListener
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.util.StringConverter
import java.time.Duration

/**
 * 实时对局的动作选择、单次执行设置和反馈面板。
 * @author 肖嘉威
 * @date 2026/11/8 00:23
 */
internal class GameDebugPane(
    private val onChoiceSelectionChanged: () -> Unit = {},
    private val onExecutionChanged: () -> Unit = {},
    private val submit: (Decision.Action) -> String?,
) : VBox(8.0) {
    private data class EntityItem(val id: Int, val name: String) {
        override fun toString() = if (id == 0) name else "$name [$id]"
    }

    private var snapshot: GameSnapshot? = null
    private var playerId: Int? = null
    private var ready = false
    private var updating = false
    private var actions = emptyList<GameAction>()
    private var choice: ChoiceView.Preparation.Ready? = null
    private var renderedFeedback: Pair<List<ActionFeedback>, String>? = null
    private val source = ComboBox<EntityItem>().apply { id = "debugSource"; promptText = "动作来源" }
    private val target = ComboBox<EntityItem>().apply { id = "debugTarget"; promptText = "动作目标" }
    private val action = ComboBox<GameAction>().apply { id = "debugAction"; promptText = "选择动作" }
    private val position = ComboBox<Int>().apply { id = "debugPosition"; promptText = "放置位置" }
    private val candidates = ListView<EntityItem>().apply {
        id = "debugCandidates"
        prefHeight = 150.0
    }
    private val extraTarget = ComboBox<EntityItem>().apply { id = "debugExtraTarget"; promptText = "后续目标"; maxWidth = Double.MAX_VALUE }
    private val extraTargets = ListView<EntityItem>().apply { id = "debugExtraTargets"; prefHeight = 65.0 }
    private val addTarget = Button("追加").apply { id = "debugAddTarget"; setOnAction { extraTarget.value?.let { extraTargets.items += it } } }
    private val removeTarget = Button("移除").apply {
        setOnAction { extraTargets.selectionModel.selectedIndex.takeIf { it >= 0 }?.let(extraTargets.items::removeAt) }
    }
    private val targetSequence = VBox(6.0, HBox(6.0, extraTarget, addTarget, removeTarget), extraTargets)
    private val execute = Button("执行动作").apply { id = "debugExecute"; maxWidth = Double.MAX_VALUE }
    var canEndTurn = false
        private set
    private val feedback = TextArea().apply {
        id = "debugFeedback"; isEditable = false; isWrapText = true; prefRowCount = 6
        promptText = "动作执行结果"
    }
    private val sourcePicker = ToggleButton("来源").apply { isSelected = true; tooltip = Tooltip("在棋盘上选择来源") }
    private val targetPicker = ToggleButton("目标").apply { id = "debugTargetPicker"; tooltip = Tooltip("在棋盘上选择目标") }
    private val logConfirmation = CheckBox("日志确认").apply { id = "debugLogConfirmation"; isAllowIndeterminate = true; isIndeterminate = true }
    private val visualConfirmation = CheckBox("视觉确认").apply { isAllowIndeterminate = true; isIndeterminate = true }
    private val checkTarget = CheckBox("目标检查").apply { isAllowIndeterminate = true; isIndeterminate = true }
    private val readiness = ComboBox<String>().apply {
        items.setAll("来源检查：继承设置", "来源检查：跳过", "来源检查：立即检查", "来源检查：等待就绪", "来源检查：等待后执行")
        selectionModel.selectFirst()
    }
    private val timeout = TextField().apply { id = "debugTimeout"; promptText = "确认超时（秒，留空继承）" }
    private val sourceTimeout = TextField().apply { promptText = "来源等待（秒，留空继承）" }
    private val targetTimeout = TextField().apply { promptText = "目标等待（秒，留空继承）" }

    init {
        styleClass += "debug-pane"
        prefWidth = 320.0; minWidth = 300.0; maxWidth = 320.0
        val pickers = ToggleGroup()
        sourcePicker.toggleGroup = pickers; targetPicker.toggleGroup = pickers
        action.maxWidth = Double.MAX_VALUE
        source.maxWidth = Double.MAX_VALUE; target.maxWidth = Double.MAX_VALUE
        HBox.setHgrow(source, Priority.ALWAYS); HBox.setHgrow(target, Priority.ALWAYS)
        HBox.setHgrow(extraTarget, Priority.ALWAYS)
        action.converter = object : StringConverter<GameAction>() {
            override fun toString(value: GameAction?) = value?.let(::describe).orEmpty()
            override fun fromString(value: String): GameAction? = null
        }
        position.converter = object : StringConverter<Int>() {
            override fun toString(value: Int?) = if (value == null || value < 0) "自动放置" else "第 ${value + 1} 个位置"
            override fun fromString(value: String): Int? = null
        }
        for (control in listOf(logConfirmation, visualConfirmation, checkTarget))
            control.tooltip = Tooltip("横线：继承设置；勾选：开启；空白：关闭。仅作用于下一次提交。")
        val options = TitledPane("本次执行设置", VBox(7.0,
            HBox(8.0, logConfirmation, visualConfirmation, checkTarget), readiness,
            timeout, sourceTimeout, targetTimeout,
        )).apply { isExpanded = false }
        val form = VBox(8.0, HBox(6.0, sourcePicker, source), HBox(6.0, targetPicker, target),
            action, position, candidates, targetSequence, options, execute)
        val scroll = ScrollPane(form).apply {
            isFitToWidth = true; hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER; minHeight = 220.0
        }
        children.setAll(scroll, feedback)
        setVgrow(scroll, Priority.ALWAYS)
        source.setOnAction { if (!updating) refreshActions() }
        target.setOnAction { if (!updating) refreshActions() }
        action.setOnAction { if (!updating) { extraTargets.items.clear(); refreshParameters() } }
        candidates.selectionModel.selectedItems.addListener(ListChangeListener {
            refreshExecution()
            if (!updating) onChoiceSelectionChanged()
        })
        for (field in listOf(timeout, sourceTimeout, targetTimeout)) field.textProperty().addListener { _, _, _ -> refreshExecution() }
        execute.setOnAction {
            selectedAction()?.let(::submitAction)
        }
        refreshParameters()
    }

    fun endTurn() {
        if (canEndTurn) actions.filterIsInstance<GameAction.EndTurn>().firstOrNull()?.let(::submitAction)
    }

    private fun submitAction(selected: GameAction) {
        val state = snapshot ?: return
        val decision = Decision.Action(selected, duration(timeout),
            ConfirmationOptions(boolean(logConfirmation), boolean(visualConfirmation)),
            basedOn = Observation(state, ready).forPlayer(playerId ?: return),
            interaction = InteractionOptions(
                sourceReadiness = InputReadinessPolicyEnum.entries.getOrNull(readiness.selectionModel.selectedIndex - 1),
                checkTarget = boolean(checkTarget), readinessTimeout = duration(sourceTimeout), targetTimeout = duration(targetTimeout),
            ))
        val rejected = submit(decision)
        if (rejected != null) feedback.text = rejected
        else {
            ready = false
            feedback.text = "已提交：${describe(selected)}"
            logConfirmation.isIndeterminate = true; visualConfirmation.isIndeterminate = true; checkTarget.isIndeterminate = true
            readiness.selectionModel.selectFirst()
            timeout.clear(); sourceTimeout.clear(); targetTimeout.clear()
        }
        refreshExecution()
    }

    fun update(state: GameSnapshot?, player: Int?, canExecute: Boolean, records: List<ActionFeedback>, detail: String) {
        ready = canExecute
        if (snapshot?.version != state?.version || playerId != player) {
            val oldChoice = choice?.offer
            val oldVersion = snapshot?.version
            snapshot = state; playerId = player
            choice = if (state != null && player != null) {
                state.choices.values.singleOrNull { it.playerId == player && it.status == ChoiceStatusEnum.OFFERED }?.let {
                    val view = when (it.kind) {
                        ChoiceKindEnum.MULLIGAN -> if (state.gameType == "GT_BATTLEGROUNDS") null else ChoiceView.mulligan(state, player)
                        ChoiceKindEnum.GENERAL -> ChoiceView.choice(state, player, it.id)
                        else -> null
                    }
                    view?.prepare() as? ChoiceView.Preparation.Ready
                }
            } else null
            actions = if (state != null && player != null && choice == null) {
                val heroes = BattlegroundsActions.heroSelections(state, player)
                if (heroes.isNotEmpty()) heroes else {
                    val legal = LegalActions.available(state, player)
                    if (legal.isEmpty()) emptyList() else legal + EmoteEnum.entries.map(GameAction::SendEmote) + GameAction.Concede()
                }
            } else emptyList()
            updating = true
            val selectedIds = if (oldChoice?.key == choice?.offer?.key && oldChoice?.kind == choice?.offer?.kind &&
                oldVersion?.sessionId == state?.version?.sessionId && oldVersion?.epoch == state?.version?.epoch
            ) candidates.selectionModel.selectedItems.map { it.id } else emptyList()
            candidates.selectionModel.clearSelection()
            candidates.selectionModel.selectionMode =
                if ((choice?.maxChoices ?: 0) > 1) SelectionMode.MULTIPLE else SelectionMode.SINGLE
            candidates.items.setAll(choice?.candidates?.map { entityItem(it.id) }.orEmpty())
            candidates.items.forEachIndexed { index, item -> if (item.id in selectedIds) candidates.selectionModel.select(index) }
            selectItems(source, listOf(EntityItem(0, "全部来源")) + actions.mapNotNull(::sourceId).distinct().map(::entityItem))
            updating = false
            refreshActions()
            onChoiceSelectionChanged()
        }
        val history = records.takeLast(12).joinToString("\n\n") { record ->
            val status = when (record.status) {
                ActionFeedback.StatusEnum.SENT -> "输入已发送"
                ActionFeedback.StatusEnum.EXECUTED -> "输入已完成"
                ActionFeedback.StatusEnum.ACCEPTED_AWAITING_CHOICE -> "等待选择"
                ActionFeedback.StatusEnum.CONFIRMED -> "已确认"
                ActionFeedback.StatusEnum.REJECTED -> "已拒绝"
                ActionFeedback.StatusEnum.TIMED_OUT -> "确认超时"
                ActionFeedback.StatusEnum.UNKNOWN -> "结果未知"
            }
            "$status · ${describe(record.action)}\n${record.detail}\n日志证据：${record.evidence.log} · 视觉证据：${record.evidence.visual}"
        }
        val text = if (history.isEmpty()) detail else "$detail\n\n$history"
        val nextFeedback = records to detail
        if (renderedFeedback != nextFeedback) {
            renderedFeedback = nextFeedback
            feedback.text = text
            feedback.scrollTop = Double.MAX_VALUE
        }
        refreshExecution()
    }

    fun pickEntity(id: Int) {
        if (choice != null) {
            val index = candidates.items.indexOfFirst { it.id == id }
            if (index >= 0) {
                if (choice!!.maxChoices == 1 && choice!!.minChoices > 0) candidates.selectionModel.clearAndSelect(index)
                else if (candidates.selectionModel.isSelected(index)) candidates.selectionModel.clearSelection(index)
                else candidates.selectionModel.select(index)
            }
        } else if (targetPicker.isSelected) {
            target.items.firstOrNull { it.id == id }?.let { target.value = it }
        } else {
            source.items.firstOrNull { it.id == id }?.let {
                source.value = it
            }
        }
    }

    val selectedChoiceIds: Set<Int>?
        get() = choice?.let { candidates.selectionModel.selectedItems.mapTo(linkedSetOf()) { item -> item.id } }

    private fun refreshActions() {
        updating = true
        val from = actions.filter { source.value?.id in listOf(null, 0) || sourceId(it) == source.value.id }
        selectItems(target, listOf(EntityItem(0, "全部目标")) + from.mapNotNull(::targetId).distinct().map(::entityItem))
        val selected = action.value
        action.items.setAll(from.filter { target.value?.id in listOf(null, 0) || targetId(it) == target.value.id })
        action.value = action.items.firstOrNull { it == selected } ?: action.items.firstOrNull()
        if (selected != action.value) extraTargets.items.clear()
        updating = false
        refreshParameters()
    }

    private fun refreshParameters() {
        val selected = action.value
        val canPlace = selected is GameAction.MoveMinion || selected is GameAction.PlayCard &&
                snapshot?.entities?.get(selected.entityId)?.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION)
        val positions = if (selected is GameAction.MoveMinion) {
            actions.filterIsInstance<GameAction.MoveMinion>().filter { it.entityId == selected.entityId }.map { it.position }
        } else if (canPlace) {
            val count = snapshot?.entities?.values?.count {
                it.controllerId == playerId && it.zone == ZoneEnum.PLAY && it.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.LOCATION)
            } ?: 0
            (-1..count).toList()
        } else emptyList()
        val previous = position.value
        position.items.setAll(positions)
        position.value = (selected as? GameAction.MoveMinion)?.position ?: previous?.takeIf { it in positions } ?: positions.firstOrNull()
        val multipleTargets = selected is GameAction.PlayCard && selected.targetEntityId != null
        if (!multipleTargets) extraTargets.items.clear()
        selectItems(extraTarget, snapshot?.entities?.values?.filter {
            it.zone == ZoneEnum.PLAY && it.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.HERO)
        }?.map { entityItem(it.id) }.orEmpty())
        for (node in listOf(source.parent, target.parent, action)) {
            node.isVisible = choice == null; node.isManaged = node.isVisible
        }
        candidates.isVisible = choice != null; candidates.isManaged = candidates.isVisible
        position.isVisible = canPlace; position.isManaged = canPlace
        targetSequence.isVisible = multipleTargets; targetSequence.isManaged = multipleTargets
        refreshExecution()
    }

    internal fun selectedAction(): GameAction? {
        val offered = choice
        if (offered != null) {
            val ids = candidates.selectionModel.selectedItems.map { it.id }
            if (ids.size !in offered.minChoices..offered.maxChoices) return null
            return if (offered.offer.kind == ChoiceKindEnum.MULLIGAN) GameAction.Mulligan(ids)
                else GameAction.Choose(offered.offer.id, ids)
        }
        val selected = action.value ?: return null
        return when (selected) {
            is GameAction.PlayCard -> GameAction.PlayCard(
                selected.entityId, selected.targetEntityIds + extraTargets.items.map { it.id },
                position.value?.takeIf { it >= 0 }, selected.choiceEntityId
            )
            is GameAction.MoveMinion -> position.value?.let { GameAction.MoveMinion(selected.entityId, it) }
            else -> selected
        }
    }

    private fun refreshExecution() {
        val invalidTimeout = listOf(timeout, sourceTimeout, targetTimeout).any {
            it.text.isNotBlank() && (it.text.toLongOrNull()?.let { value -> value in 1..3600 } != true)
        }
        val reason = when {
            !ready -> "等待当前对局就绪或动作执行完成"
            selectedAction() == null -> choice?.let { "请选择 ${it.minChoices}～${it.maxChoices} 个候选" } ?: "当前没有可执行动作"
            invalidTimeout -> "等待时间应为 1～3600 秒的整数"
            else -> null
        }
        execute.isDisable = reason != null
        execute.tooltip = reason?.let(::Tooltip)
        val endTurnEnabled = ready && !invalidTimeout && actions.any { it is GameAction.EndTurn }
        if (canEndTurn != endTurnEnabled) {
            canEndTurn = endTurnEnabled
            onExecutionChanged()
        }
        execute.text = when (choice?.offer?.kind) {
            ChoiceKindEnum.MULLIGAN -> if (candidates.selectionModel.isEmpty) "保留全部手牌" else "替换选中手牌"
            ChoiceKindEnum.GENERAL -> "提交选择"
            else -> "执行动作"
        }
    }

    private fun selectItems(combo: ComboBox<EntityItem>, items: List<EntityItem>) {
        val id = combo.value?.id
        combo.items.setAll(items)
        combo.value = items.firstOrNull { it.id == id } ?: items.firstOrNull()
    }

    private fun entityItem(id: Int): EntityItem {
        val entity = snapshot?.entities?.get(id)
        return EntityItem(
            id,
            entity?.name?.takeIf { it.isNotBlank() } ?: entity?.cardId?.takeIf(String::isNotBlank) ?: "未知实体")
    }

    private fun sourceId(value: GameAction): Int? = when (value) {
        is GameAction.PlayCard -> value.entityId
        is GameAction.Attack -> value.attackerId
        is GameAction.UsePower -> value.entityId
        is GameAction.Trade -> value.entityId
        is GameAction.Forge -> value.entityId
        is GameAction.Buy -> value.entityId
        is GameAction.Sell -> value.entityId
        is GameAction.Refresh -> value.entityId
        is GameAction.Freeze -> value.entityId
        is GameAction.UpgradeTavern -> value.entityId
        is GameAction.ActivateTavernButton -> value.entityId
        is GameAction.MoveMinion -> value.entityId
        is GameAction.SelectHero -> value.entityId
        else -> null
    }

    private fun targetId(value: GameAction): Int? = when (value) {
        is GameAction.PlayCard -> value.targetEntityId
        is GameAction.Attack -> value.targetId
        is GameAction.UsePower -> value.targetEntityId
        else -> null
    }

    private fun describe(value: GameAction): String {
        val name = when (value) {
            is GameAction.PlayCard -> "出牌"
            is GameAction.Attack -> "攻击"
            is GameAction.UsePower -> "使用能力" + (value.abilityEntityId?.let { " · ${entityItem(it)}" } ?: "")
            is GameAction.Trade -> "交易"
            is GameAction.Forge -> "锻造"
            is GameAction.Buy -> "购买"
            is GameAction.Sell -> "出售"
            is GameAction.Refresh -> "刷新商店"
            is GameAction.Freeze -> "冻结／解冻商店"
            is GameAction.UpgradeTavern -> "升级酒馆"
            is GameAction.ActivateTavernButton -> "酒馆机制"
            is GameAction.MoveMinion -> "移动至第 ${value.position + 1} 个位置"
            is GameAction.SelectHero -> "选择英雄"
            is GameAction.EndTurn -> "结束回合"
            is GameAction.Concede -> "投降"
            is GameAction.Mulligan -> "换牌：${value.entityIds.joinToString { entityItem(it).toString() }}"
            is GameAction.Choose -> "选择：${value.entityIds.joinToString { entityItem(it).toString() }}"
            is GameAction.SendEmote -> "表情：" + when (value.emote) {
                EmoteEnum.THANKS -> "感谢"; EmoteEnum.PRAISE -> "称赞"; EmoteEnum.GREET -> "问候"
                EmoteEnum.THREATEN -> "威胁"; EmoteEnum.ERROR -> "失误"; EmoteEnum.WONDER -> "惊叹"
            }
        }
        val targets = if (value is GameAction.PlayCard) value.targetEntityIds else listOfNotNull(targetId(value))
        return name + (sourceId(value)?.let { " · ${entityItem(it)}" } ?: "") +
                ((value as? GameAction.PlayCard)?.choiceEntityId?.let { " · 抉择 ${entityItem(it)}" } ?: "") +
                targets.joinToString("") { " → ${entityItem(it)}" } +
                ((value as? GameAction.PlayCard)?.position?.let { " · 位置 ${it + 1}" } ?: "")
    }

    private fun boolean(control: CheckBox): Boolean? = if (control.isIndeterminate) null else control.isSelected
    private fun duration(control: TextField): Duration? = control.text.toLongOrNull()?.let(Duration::ofSeconds)
}
