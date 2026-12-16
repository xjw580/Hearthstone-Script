package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.hs.app.controller.javafx.view.WorkRuleSettingsView

import club.xiaojiawei.hs.app.service.WorkSchedule
import club.xiaojiawei.hs.app.utils.WindowUtil
import javafx.collections.FXCollections
import club.xiaojiawei.controls.Modal
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.controls.Time
import club.xiaojiawei.controls.ico.EditIco
import club.xiaojiawei.controls.ico.HelpIco
import club.xiaojiawei.hs.app.auth.AuthException
import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.bean.WorkRule
import club.xiaojiawei.hs.app.bean.WorkRuleSet
import club.xiaojiawei.hs.app.bean.WorkTime
import club.xiaojiawei.hs.app.component.tableview.NumCallback
import club.xiaojiawei.hs.app.component.tableview.TableDragCallback
import club.xiaojiawei.hs.app.enums.DEFAULT_OPERATIONS
import club.xiaojiawei.hs.host.OperateEnum
import club.xiaojiawei.hs.host.WorkSchedule as HostWorkSchedule
import club.xiaojiawei.hs.host.WorkScheduleDraft
import club.xiaojiawei.hs.app.service.toHostRule
import club.xiaojiawei.hs.app.service.toHostRuleSet
import club.xiaojiawei.hs.app.service.toWindowsRule
import club.xiaojiawei.hs.app.service.toWindowsRuleSet
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.plugin.StrategyCatalogEntry
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.app.status.WorkRuleStatus
import club.xiaojiawei.hs.app.strategy.mode.RunModeNavigation
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.sdk.RunModeEnum
import club.xiaojiawei.kt.dsl.StyleSize
import club.xiaojiawei.kt.dsl.comboBox
import club.xiaojiawei.kt.dsl.hbox
import club.xiaojiawei.tablecell.TextFieldTableCellUI
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.binding.Bindings
import javafx.css.PseudoClass
import javafx.collections.ListChangeListener
import club.xiaojiawei.kt.dsl.config
import javafx.collections.ObservableList
import javafx.event.ActionEvent
import javafx.event.EventHandler
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Cursor
import javafx.scene.Node
import javafx.scene.input.KeyCode
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.control.*
import javafx.scene.control.cell.CheckBoxTableCell
import javafx.scene.layout.FlowPane
import javafx.scene.layout.HBox
import javafx.scene.layout.VBox
import javafx.scene.text.Text
import javafx.util.Duration
import javafx.util.StringConverter
import java.net.URL
import java.util.*
import kotlin.collections.addAll
import kotlin.collections.plus

private const val SELECTED_OPERATION_STYLE_CLASS = "label-ui-success"

private const val GLOBAL_SETTINGS = "全局设置"

private val STRATEGY_CONFLICT = PseudoClass.getPseudoClass("strategy-conflict")

private const val EDIT_STYLE =
    "-fx-border-radius:10;-fx-background-color: transparent;-fx-border-width: 1;-fx-border-color:gray;-fx-background-insets: 0"

/**
 * @author 肖嘉威
 * @date 2025/4/8 12:18
 */
class WorkRuleSettingsController : WorkRuleSettingsView(),
    Initializable,
    StageHook {

    private var progressContext: ProgressModal.ProgressContext? = null

    private lateinit var workRuleSet: ObservableList<WorkRuleSet>

    private val dateComboBoxList = mutableListOf<ComboBox<WorkRuleSet?>>()

    private val accounts = FXCollections.observableArrayList<LoginProfile?>()
    private val accountConverter = SimpleObjectProperty<StringConverter<LoginProfile?>>()
    private val strategyChoices = FXCollections.observableArrayList<String?>()
    private val strategyConverter = SimpleObjectProperty<StringConverter<String?>>()
    private var strategyNames = emptyMap<String, String>()
    private var refreshingStrategies = false
    private val strategyListener = ListChangeListener<StrategyCatalogEntry> { refreshStrategies() }
    private var accountRefresh = 0L
    private var refreshingAccounts = false

    private var isInit = false

    override fun initialize(
        p0: URL?,
        p1: ResourceBundle?,
    ) {
        progressContext = progressModal.show()
        workRuleSet = workRuleSetTable.items
    }

    fun reloadData() {
        loadWorkRuleSet()
        refreshStrategies()
        showDays(ConfigExUtil.getWorkRuleSetting())
        runUI { refreshAccounts() }
    }

    override fun onShowing() {
        super.onShowing()
        UnifiedStrategyManager.strategies.removeListener(strategyListener)
        UnifiedStrategyManager.strategies.addListener(strategyListener)
        if (isInit) {
            reloadData()
            return
        }
        workRuleSetTable.rowFactory = TableDragCallback<WorkRuleSet, WorkRuleSet> { items, from, to ->
            val days = selectedDays()
            isSetAllDate = true
            try {
                WorkScheduleDraft.move(items, from, to)
            } finally {
                showDays(days)
            }
        }
        selectedWorkRuleTable.rowFactory =
            object : TableDragCallback<WorkRule, WorkRule>() {
                override fun call(pTableView: TableView<WorkRule?>): TableRow<WorkRule?>? =
                    super.call(pTableView)?.apply {
                        val conflict = itemProperty().flatMap { rule ->
                            rule?.let {
                                Bindings.createStringBinding(
                                    { strategyModeConflict(rule) },
                                    rule.runModeProperty, rule.strategyIdProperty, rule.enableProperty,
                                    UnifiedStrategyManager.strategies,
                                    UnifiedStrategyManager.selectedProperty,
                                    UnifiedStrategyManager.runModeProperty,
                                )
                            }
                        }
                        val conflictTip = Tooltip().apply { textProperty().bind(conflict) }
                        tooltipProperty().bind(
                            Bindings.createObjectBinding(
                                { conflictTip.takeIf { !conflict.value.isNullOrEmpty() } }, conflict
                            )
                        )
                        conflict.addListener { _, _, message ->
                            pseudoClassStateChanged(STRATEGY_CONFLICT, !message.isNullOrEmpty())
                        }
                        pseudoClassStateChanged(STRATEGY_CONFLICT, !conflict.value.isNullOrEmpty())
                    }

                override fun dragged(srcIndex: Int, destIndex: Int) {
                    val workRuleSet = workRuleSetTable.selectionModel.selectedItem ?: return
                    workRuleSet.setRules(selectedWorkRuleTable.items.toList())
                }
            }
        isInit = true
        initTimeRuleSetTable()
        initSelectedTimeRuleTable()
        initApplyRulePane()

        dateComboBoxList.addAll(
            listOf(
                everyDayComboBox.apply {
                    items = workRuleSetTable.items
                    valueProperty().addListener { _, _, value ->
                        if (!isSetAllDate && value != null && dateComboBoxList.drop(1).any { it.value != value }) {
                            showDays(scheduleDraft().setEveryDay(value.id).days)
                        }
                    }
                },
                monComboBox.apply { checkEveryDate(this) },
                tueComboBox.apply { checkEveryDate(this) },
                wedComboBox.apply { checkEveryDate(this) },
                thuComboBox.apply { checkEveryDate(this) },
                friComboBox.apply { checkEveryDate(this) },
                satComboBox.apply { checkEveryDate(this) },
                sunComboBox.apply { checkEveryDate(this) },
            ),
        )
        reloadData()
        if (workRuleSetTable.items.isNotEmpty()) {
            workRuleSetTable.selectionModel.selectFirst()
        }
        progressContext?.finish()
        progressContext = null
    }

    override fun onHidden() {
        UnifiedStrategyManager.strategies.removeListener(strategyListener)
    }

    private fun refreshStrategies() {
        val names = UnifiedStrategyManager.strategies.associate { it.key to it.displayName }
        val referenced = workRuleSet.flatMap { it.getRules() }.mapNotNull { it.strategyId }
        val choices = (listOf(null, "") + names.keys + referenced).distinct()
        if (names == strategyNames && choices == strategyChoices && strategyConverter.get() != null) return
        refreshingStrategies = true
        try {
            strategyNames = names
            if (strategyChoices != choices) strategyChoices.setAll(choices)
            strategyConverter.set(object : StringConverter<String?>() {
                override fun toString(value: String?): String = when (value) {
                    null -> GLOBAL_SETTINGS
                    "" -> "未选择策略"
                    else -> names[value] ?: "$value（不可用）"
                }

                override fun fromString(value: String?): String? = null
            })
        } finally {
            refreshingStrategies = false
        }
    }

    private var isSetAllDate = false

    private fun checkEveryDate(dateComboBox: ComboBox<WorkRuleSet?>) {
        dateComboBox.items = workRuleSetTable.items
        dateComboBox.valueProperty().addListener { _, _, _ ->
            if (isSetAllDate) return@addListener
            everyDayComboBox.value = dateComboBoxList.drop(1).map { it.value }.distinct().singleOrNull()
        }
    }

    private fun initApplyRulePane() {
        val converter =
            object : StringConverter<WorkRuleSet?>() {
                override fun toString(p0: WorkRuleSet?): String? = p0?.getName()

                override fun fromString(p0: String?): WorkRuleSet? = null
            }
        everyDayComboBox.converter = converter
        monComboBox.converter = converter
        tueComboBox.converter = converter
        wedComboBox.converter = converter
        thuComboBox.converter = converter
        friComboBox.converter = converter
        satComboBox.converter = converter
        sunComboBox.converter = converter
    }

    private fun initTimeRuleSetTable() {
        workRuleSetTable.isEditable = true
        workRuleSetTable.selectionModel.selectedItemProperty().addListener { _, _, newValue ->
            if (newValue == null) {
                selectedWorkRuleTable.items.clear()
                return@addListener
            }
            selectedWorkRuleTable.items.setAll(newValue.getRules())
        }
        noSetCol.cellValueFactory = NumCallback()
        nameSetCol.isEditable = true
        nameSetCol.setCellValueFactory { cellData -> cellData.value.nameProperty() }
        nameSetCol.setCellFactory { p ->
            object : TextFieldTableCellUI<WorkRuleSet?, String?>(
                object : StringConverter<String?>() {
                    override fun toString(`object`: String?): String? = `object`

                    override fun fromString(string: String?): String? = string
                },
            ) {
                override fun cancelEdit() {
                    if (workRuleSetTable.items[index].id.isEmpty()) {
                        super.cancelEdit()
                        notificationManager.showInfo("不允许修改该规则", 2)
                        return
                    }
                    super.commitEdit(node.text)
                    updateDateComboBoxItems()
                }

                override fun commitEdit(p0: String?) {
                    if (workRuleSetTable.items[index].id.isEmpty()) {
                        super.cancelEdit()
                        notificationManager.showInfo("不允许修改该规则", 2)
                        return
                    }
                    super.commitEdit(p0)
                    updateDateComboBoxItems()
                }
            }
        }
    }

    private fun selectedDays() = dateComboBoxList.drop(1).map { it.value?.id.orEmpty() }

    private fun scheduleDraft() = WorkScheduleDraft(
        workRuleSet.map(WorkRuleSet::toHostRuleSet),
        selectedDays(),
    )

    private fun updateDateComboBoxItems() = showDays(selectedDays())

    private fun loadWorkRuleSet() {
        val workRuleSet = WorkRuleStatus.readOnlyWorkRuleSet().get()
        val selectedItem = workRuleSetTable.selectionModel.selectedItem
        this.workRuleSet.setAll(workRuleSet.map { it.clone() })
        workRuleSetTable.selectionModel.select(selectedItem)
        workRuleSetTable.refresh()
    }

    private fun showDays(days: List<String>) {
        require(days.size == 7) { "周排班必须包含周一至周日的七项设置" }
        isSetAllDate = true
        try {
            dateComboBoxList.drop(1).forEachIndexed { index, box ->
                box.value = null
                box.value = workRuleSet.find { it.id == days[index] }
            }
            everyDayComboBox.value = null
            everyDayComboBox.value = dateComboBoxList.drop(1).map { it.value }.distinct().singleOrNull()
        } finally {
            isSetAllDate = false
        }
    }

    private fun initSelectedTimeRuleTable() {
        accountCol.setCellValueFactory { it.value.accountProperty }
        accountCol.setCellFactory {
            object : RuleTableCell<LoginProfile?>() {
                init {
                    accountConverter.addListener { _, _, _ -> refreshDisplay() }
                }

                override fun formatValue(value: LoginProfile?): String =
                    accountConverter.get()?.toString(value) ?: GLOBAL_SETTINGS

                private val selector by lazy {
                    ComboBox(accounts).apply {
                        config { styleNormal(StyleSize.SMALL) }
                        maxWidth = Double.MAX_VALUE
                        promptText = GLOBAL_SETTINGS
                        converterProperty().bind(accountConverter)
                        tooltip = Tooltip().apply {
                            textProperty().bind(
                                Bindings.createStringBinding(
                                    { converter?.toString(value).orEmpty() }, converterProperty(), valueProperty()
                                )
                            )
                        }
                        setOnAction {
                            if (isEditing && !updating && !refreshingAccounts) commitEdit(value)
                        }
                    }.also { box ->
                        box.converterProperty().addListener { _, _, _ ->
                            updating = true
                            try {
                                box.value = rule?.account
                            } finally {
                                updating = false
                            }
                        }
                    }
                }
                override val content: Node get() = selector
                override fun showValue(value: LoginProfile?) {
                    selector.value = value
                }
            }
        }

        selectedWorkRuleTable.isEditable = true

        selectedTimeCol.setCellValueFactory { cellData -> cellData.value.workTimeProperty }
        selectedTimeCol.setCellFactory {
            object : RuleTableCell<WorkTime?>() {
                private val startTime by lazy { Time() }
                private val endTime by lazy { Time() }
                override val content: Node by lazy {
                    startTime.readOnlyTimeProperty().addListener { _, _, value ->
                        if (!isEditing || updating || value == null) return@addListener
                        rule?.workTime?.startTime = WorkTime.pattern.format(value)
                        if (value > endTime.localTime) endTime.localTime = value
                    }
                    endTime.readOnlyTimeProperty().addListener { _, _, value ->
                        if (!isEditing || updating || value == null) return@addListener
                        rule?.workTime?.endTime = WorkTime.pattern.format(value)
                        if (value < startTime.localTime) startTime.localTime = value
                    }
                    HBox(3.0, startTime, Text("-"), endTime).apply {
                        padding = Insets(1.0)
                        alignment = Pos.CENTER
                    }
                }

                override fun formatValue(value: WorkTime?): String =
                    "${value?.startTime.orEmpty()} - ${value?.endTime.orEmpty()}"

                override fun showValue(value: WorkTime?) {
                    startTime.localTime = value?.parseStartTime()
                    endTime.localTime = value?.parseEndTime()
                }
            }
        }

        selectedAfterOperationCol.setCellValueFactory { it.value.operatesProperty }
        selectedAfterOperationCol.setCellFactory {
            object : RuleTableCell<Set<OperateEnum>?>() {
                override fun formatValue(value: Set<OperateEnum>?): String =
                    value.orEmpty().sortedBy { it.order }.joinToString("、") { it.value }

                private val labels by lazy {
                    OperateEnum.entries.sortedBy { it.order }.associateWith { operation ->
                        Label(operation.value).apply {
                            styleClass.addAll("label-ui", "label-ui-small", SELECTED_OPERATION_STYLE_CLASS, "radius-ui")
                            managedProperty().bind(visibleProperty())
                            if (operation == OperateEnum.SLEEP_SYSTEM || operation == OperateEnum.LOCK_SCREEN) {
                                contentDisplay = ContentDisplay.RIGHT
                                graphic = Label().apply {
                                    graphic = HelpIco()
                                    tooltip = Tooltip(
                                        if (operation == OperateEnum.SLEEP_SYSTEM) "在Windows设置中关闭唤醒电脑需要重新登录选项"
                                        else "锁屏后无法自动解锁"
                                    ).apply { showDuration = Duration.seconds(60.0) }
                                }
                            }
                        }
                    }
                }
                override val content: Node by lazy {
                    HBox().apply {
                        alignment = Pos.CENTER
                        spacing = 5.0
                        children.addAll(labels.values)
                        children.add(Button().apply {
                            graphic = EditIco("main-color")
                            style = EDIT_STYLE
                            cursor = Cursor.HAND
                            setOnAction { rule?.let { handleEditOperations(it) } }
                        })
                    }
                }

                override fun showValue(value: Set<OperateEnum>?) {
                    labels.forEach { (operation, label) -> label.isVisible = value?.contains(operation) == true }
                }
            }
        }

        selectedRunModeCol.setCellValueFactory { it.value.runModeProperty }
        val runModes = listOf(null) + RunModeEnum.entries.filter { it in RunModeNavigation.supportedModes }
        selectedRunModeCol.setCellFactory {
            object : RuleTableCell<RunModeEnum?>() {
                override fun formatValue(value: RunModeEnum?): String = value?.comment ?: GLOBAL_SETTINGS

                private val selector by lazy {
                    comboBox(runModes) {
                        styleNormal(StyleSize.SMALL)
                        promptText(GLOBAL_SETTINGS)
                        converter { it?.comment ?: GLOBAL_SETTINGS }
                    }.also { box ->
                        box.setOnAction {
                            if (isEditing && !updating) commitEdit(box.value)
                        }
                    }
                }
                override val content: Node get() = selector
                override fun showValue(value: RunModeEnum?) {
                    selector.value = value
                }
            }
        }

        selectedStrategyCol.setCellValueFactory { it.value.strategyIdProperty }
        selectedStrategyCol.setCellFactory {
            object : RuleTableCell<String?>() {
                init {
                    strategyConverter.addListener { _, _, _ -> refreshDisplay() }
                }

                override fun formatValue(value: String?): String =
                    strategyConverter.get()?.toString(value) ?: GLOBAL_SETTINGS

                private val selector by lazy {
                    comboBox<String?> {
                        styleNormal(StyleSize.SMALL)
                        promptText(GLOBAL_SETTINGS)
                    }.apply {
                        items = strategyChoices
                        converterProperty().bind(strategyConverter)
                    }.also { box ->
                        box.setOnAction {
                            if (isEditing && !updating && !refreshingStrategies) commitEdit(box.value)
                        }
                        box.converterProperty().addListener { _, _, _ ->
                            updating = true
                            try {
                                box.value = rule?.strategyId
                            } finally {
                                updating = false
                            }
                        }
                    }
                }
                override val content: Node get() = selector
                override fun showValue(value: String?) {
                    selector.value = value
                }
            }
        }

        selectedDeckPosCol.setCellValueFactory { it.value.deckPosProperty }
        selectedDeckPosCol.setCellFactory {
            object : RuleTableCell<Set<Int>?>() {
                override fun formatValue(value: Set<Int>?): String =
                    value?.sorted()?.joinToString(",")?.ifEmpty { "未指定" } ?: GLOBAL_SETTINGS

                private val positions by lazy { Text() }
                override val content: Node by lazy {
                    HBox(5.0, positions, Button().apply {
                        graphic = EditIco("main-color")
                        style = EDIT_STYLE
                        cursor = Cursor.HAND
                        setOnAction { rule?.let { handleEditDeckPos(it) } }
                    }).apply { alignment = Pos.CENTER }
                }

                override fun showValue(value: Set<Int>?) {
                    positions.text = formatValue(value)
                }
            }
        }

        selectedEnableCol.setCellValueFactory { cellData -> cellData.value.enableProperty }
        selectedEnableCol.setCellFactory { p ->
            object : CheckBoxTableCell<WorkRule, Boolean>() {
                override fun updateItem(
                    item: Boolean?,
                    empty: Boolean,
                ) {
                    super.updateItem(item, empty)
                    graphic?.let {
                        val styleClass = "check-box-ui"
                        if (!it.styleClass.contains(styleClass)) {
                            it.styleClass.add(styleClass)
                            it.styleClass.add("check-box-ui-main")
                        }
                    }
                }
            }
        }
    }

    private abstract class RuleTableCell<S> : TableCell<WorkRule, S>() {
        protected var updating = false
        protected val rule: WorkRule?
            get() = if (isEmpty) null else tableView?.items?.getOrNull(index)
        protected abstract val content: Node
        protected abstract fun formatValue(value: S?): String
        protected abstract fun showValue(value: S?)

        init {
            addEventFilter(MouseEvent.MOUSE_PRESSED) { event ->
                if (!isEmpty && !isEditing && event.button == MouseButton.PRIMARY && event.clickCount == 1) {
                    tableView.edit(-1, null)
                    tableView.selectionModel.clearAndSelect(index, tableColumn)
                    tableView.focusModel.focus(index, tableColumn)
                    tableView.requestFocus()
                    event.consume()
                }
            }
            setOnMouseClicked { event ->
                if (!isEmpty && !isEditing && event.button == MouseButton.PRIMARY && event.clickCount == 2) {
                    tableView.edit(index, tableColumn)
                    event.consume()
                }
            }
            setOnKeyPressed { event ->
                if (isEditing) {
                    when (event.code) {
                        KeyCode.ESCAPE -> cancelEdit()
                        KeyCode.ENTER -> commitEdit(item)
                        else -> return@setOnKeyPressed
                    }
                    event.consume()
                }
            }
        }

        override fun startEdit() {
            if (isEmpty) return
            super.startEdit()
            if (isEditing) refreshDisplay()
        }

        override fun commitEdit(newValue: S?) {
            super.commitEdit(newValue)
            refreshDisplay()
        }

        override fun cancelEdit() {
            super.cancelEdit()
            refreshDisplay()
        }

        override fun updateItem(item: S?, empty: Boolean) {
            super.updateItem(item, empty)
            refreshDisplay()
        }

        protected fun refreshDisplay() {
            updating = true
            try {
                if (isEmpty) {
                    text = null
                    graphic = null
                } else if (isEditing) {
                    text = null
                    graphic = content
                    showValue(item)
                } else {
                    graphic = null
                    text = formatValue(item)
                }
            } finally {
                updating = false
            }
        }
    }

    private fun handleEditDeckPos(item: WorkRule) {
        val deckPosCopy = item.deckPos.orEmpty().toMutableSet()
        val inherit = CheckBox(GLOBAL_SETTINGS).apply {
            style = "-fx-text-fill: black;"
            styleClass.addAll("check-box-ui", "check-box-ui-main")
            isSelected = item.deckPos == null
        }
        val positions = hbox {
            spacing(10.0)
            for (i in 1..9) {
                addCheckBox("$i") {
                    style("-fx-text-fill: black;")
                    styleMain()
                    selected(i in deckPosCopy)
                    addSelectedListener { _, _, newValue ->
                        if (newValue) deckPosCopy += i else deckPosCopy -= i
                    }
                }
            }
        }.apply { disableProperty().bind(inherit.selectedProperty()) }
        Modal(rootPane, "设置卡组位", VBox(12.0, inherit, positions), {
            item.deckPos = if (inherit.isSelected) null else deckPosCopy.toSet()
        }, {}).apply {
            isMaskClosable = true
        }.show()
    }

    private fun handleEditOperations(item: WorkRule) {
        val operates = item.operates
        val selectedOperateEnums = mutableSetOf<OperateEnum>()
        val content =
            FlowPane().apply {
                val selectAllLabel = Label("全选")
                val isSelectAll: () -> Unit = {
                    if (selectedOperateEnums.size == OperateEnum.entries.size) {
                        if (!selectAllLabel.styleClass.contains(SELECTED_OPERATION_STYLE_CLASS)) {
                            selectAllLabel.styleClass.add(SELECTED_OPERATION_STYLE_CLASS)
                        }
                    } else {
                        selectAllLabel.styleClass.remove(SELECTED_OPERATION_STYLE_CLASS)
                    }
                }
                children.addAll(
                    OperateEnum.entries
                        .toMutableList()
                        .apply { sortBy { it.order } }
                        .map { operation ->
                            Label(operation.value).apply label@{
                                styleClass.addAll("label-ui", "label-ui-small", "radius-ui")
                                if (operates.contains(operation)) {
                                    selectedOperateEnums.add(operation)
                                    styleClass.add(SELECTED_OPERATION_STYLE_CLASS)
                                }
                                (this@label).onMouseClicked =
                                    EventHandler { e ->
                                        if (styleClass.contains(SELECTED_OPERATION_STYLE_CLASS)) {
                                            selectedOperateEnums.remove(operation)
                                            styleClass.remove(SELECTED_OPERATION_STYLE_CLASS)
                                        } else {
                                            selectedOperateEnums.add(operation)
                                            styleClass.add(SELECTED_OPERATION_STYLE_CLASS)
                                        }
                                        isSelectAll()
                                    }
                            }
                        },
                )
                children.add(
                    selectAllLabel.apply label@{
                        styleClass.addAll("label-ui", "label-ui-small", "radius-ui")
                        isSelectAll()
                        (this@label).onMouseClicked =
                            EventHandler { e ->
                                if (styleClass.contains(SELECTED_OPERATION_STYLE_CLASS)) {
                                    selectedOperateEnums.clear()
                                    for (node in children) {
                                        node.styleClass.remove(SELECTED_OPERATION_STYLE_CLASS)
                                    }
                                } else {
                                    selectedOperateEnums.addAll(OperateEnum.values())
                                    for (node in children) {
                                        if (!node.styleClass.contains(SELECTED_OPERATION_STYLE_CLASS)) {
                                            node.styleClass.add(SELECTED_OPERATION_STYLE_CLASS)
                                        }
                                    }
                                }
                            }
                    },
                )
                cursor = Cursor.HAND
                hgap = 5.0
                vgap = 5.0
            }
        Modal(rootPane, "修改执行", content, {
            item.operates = selectedOperateEnums
        }, {})
            .apply {
                isMaskClosable = true
            }.show()
    }

    @FXML
    private fun refreshAccounts() {
        val request = ++accountRefresh
        val references = workRuleSetTable.items.flatMap { it.getRules() }.mapNotNull { it.account }.toSet()
        go {
            val names = linkedMapOf<LoginProfile, String>()
            val listed = runCatching { BattleNetAuthService.listProfiles(BattleNetAuthService.settings().profileRoot) }
            for (profile in listed.getOrDefault(emptyList())) {
                names[profile.profile] = profile.battleTag.orEmpty() +
                        (profile.invalidReason?.let { " · ${it.message}" } ?: "")
            }
            for (ref in references - names.keys) {
                names[ref] = runCatching { BattleNetAuthService.readProfile(ref) }.fold(
                    {
                        "${it.displayName} · ${it.battleTag.orEmpty()} · ${it.region.orEmpty()}" + (it.invalidReason?.let { reason -> " · ${reason.message}" }
                            ?: "")
                    },
                    { "${ref.profileId} · ${(it as? AuthException)?.code?.message ?: "配置无法读取，请重新选择"}" }
                )
            }
            runUI {
                if (request == accountRefresh) {
                    refreshingAccounts = true
                    try {
                        val choices = listOf(null) + names.keys
                        if (accounts != choices) accounts.setAll(choices)
                        accountConverter.set(object : StringConverter<LoginProfile?>() {
                            override fun toString(value: LoginProfile?): String =
                                if (value == null) GLOBAL_SETTINGS
                                else names[value] ?: "${value.profileId} · 配置不存在，请刷新或重新选择"

                            override fun fromString(value: String?): LoginProfile? = null
                        })
                    } finally {
                        refreshingAccounts = false
                    }
                    listed.exceptionOrNull()?.let { notificationManager.showWarn("账号列表无法读取，请检查账号目录", 3) }
                }
            }
        }
    }

    @FXML
    private fun manageAccounts() {
        WindowUtil.showStage(WindowEnum.ACCOUNT_MANAGEMENT, rootPane.scene.window)
    }

    @FXML
    private fun save() {
        for (set in workRuleSetTable.items) {
            for ((index, rule) in set.getRules().withIndex()) {
                val conflict = strategyModeConflict(rule) ?: continue
                accordion.expandedPane = setRulePane
                workRuleSetTable.selectionModel.select(set)
                workRuleSetTable.scrollTo(set)
                selectedWorkRuleTable.selectionModel.select(rule)
                selectedWorkRuleTable.scrollTo(rule)
                notificationManager.showWarn("${set.getName()} · 第 ${index + 1} 条：$conflict", 5)
                return
            }
        }
        val saved = BattleNetAuthService.settings()
        val conflicts = WorkSchedule.conflicts(
            workRuleSetTable.items,
            saved.selected.takeIf { saved.enabled },
            BattleNetAuthService::profileIdentity
        )
        if (conflicts.isNotEmpty()) {
            notificationManager.showWarn(conflicts.joinToString("\n"), "", 6)
            return
        }
        WorkRuleStatus.storeSchedule(workRuleSetTable.items, selectedDays())
        updateDateComboBoxItems()
        notificationManager.showSuccess("保存成功", 2)
    }

    private fun strategyModeConflict(rule: WorkRule): String? = HostWorkSchedule.strategyModeConflict(
        rule.toHostRule(),
        UnifiedStrategyManager.runModeProperty.get(),
        UnifiedStrategyManager.selectedProperty.get()?.key,
        { key -> UnifiedStrategyManager.strategies.singleOrNull { it.key == key } },
        StrategyCatalogEntry::displayName,
        { strategy, mode -> mode in strategy.runModes },
    )

    @FXML
    private fun addRulerSet(actionEvent: ActionEvent) {
        val draft = scheduleDraft().addSet("预设${workRuleSet.size + 1}")
        workRuleSet.add(draft.sets.last().toWindowsRuleSet())
        updateDateComboBoxItems()
    }

    @FXML
    private fun delRulerSet(actionEvent: ActionEvent) {
        val selected = workRuleSetTable.selectionModel.selectedItem ?: return
        if (selected.id.isEmpty()) {
            notificationManager.showInfo("不允许删除该规则", 2)
            return
        }
        val days = scheduleDraft().removeSet(selected.id).days
        workRuleSet.remove(selected)
        showDays(days)
    }

    @FXML
    private fun copyRulerSet(actionEvent: ActionEvent) {
        val selectedItem = workRuleSetTable.selectionModel.selectedItem ?: return
        val draft = scheduleDraft().copySet(selectedItem.id, "副本${workRuleSet.size + 1}")
        workRuleSet.add(draft.sets.last().toWindowsRuleSet())
        workRuleSetTable.selectionModel.selectLast()
    }

    @FXML
    private fun addRuler(actionEvent: ActionEvent) {
        val workRuleSet = workRuleSetTable.selectionModel.selectedItem ?: return
        if (workRuleSet.id.isEmpty()) {
            notificationManager.showInfo("不允许修改该规则", 2)
            return
        }
        val workRule = WorkScheduleDraft.allDayRule<LoginProfile, OperateEnum>(DEFAULT_OPERATIONS).toWindowsRule()
        workRuleSet.setRules(workRuleSet.getRules() + workRule)
        selectedWorkRuleTable.items.add(workRule)
        selectedWorkRuleTable.selectionModel.selectLast()
    }

    @FXML
    private fun delRuler(actionEvent: ActionEvent) {
        val workRule = selectedWorkRuleTable.selectionModel.selectedItem ?: return
        val workRuleSet = workRuleSetTable.selectionModel.selectedItem ?: return
        workRuleSet.setRules(
            workRuleSet.getRules().toMutableList().apply {
                remove(workRule)
            },
        )
        selectedWorkRuleTable.items.remove(workRule)
    }

    @FXML
    private fun copyRuler(actionEvent: ActionEvent) {
        val selectedItem = selectedWorkRuleTable.selectionModel.selectedItem ?: return
        val selectedRuleSeItem = workRuleSetTable.selectionModel.selectedItem ?: return
        val newItem = selectedItem.clone()
        selectedRuleSeItem.setRules(selectedRuleSeItem.getRules() + newItem)
        selectedWorkRuleTable.items.add(newItem)
        selectedWorkRuleTable.selectionModel.selectLast()
    }
}
