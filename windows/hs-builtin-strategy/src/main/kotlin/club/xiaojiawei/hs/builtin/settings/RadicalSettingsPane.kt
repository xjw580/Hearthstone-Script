package club.xiaojiawei.hs.builtin.settings

import club.xiaojiawei.controls.ico.*
import club.xiaojiawei.controls.Modal
import club.xiaojiawei.tablecell.NumberFieldTableCellUI
import club.xiaojiawei.tablecell.TextFieldTableCellUI
import club.xiaojiawei.hs.builtin.util.RadicalSettings
import club.xiaojiawei.hs.builtin.util.RadicalSettings.*
import club.xiaojiawei.hs.builtin.util.RadicalSettings.TargetEnum
import club.xiaojiawei.hs.builtin.util.RadicalTargets
import club.xiaojiawei.hs.builtin.util.CardGroupDeckCode
import club.xiaojiawei.hs.sdk.CardDefinition
import club.xiaojiawei.hs.sdk.CardDefinitions
import club.xiaojiawei.kt.ext.runUI
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.collections.transformation.FilteredList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.Clipboard
import javafx.scene.input.ClipboardContent
import javafx.scene.layout.*
import javafx.scene.shape.SVGPath
import javafx.scene.text.Text
import javafx.stage.FileChooser
import javafx.util.converter.DefaultStringConverter
import java.util.Properties
import java.util.concurrent.CompletableFuture

/**
 * 激进策略的卡牌组和权重编辑页面。
 * @author 肖嘉威
 * @date 2026/11/6 20:48
 */
internal class RadicalSettingsPane(initial: RadicalSettings, source: CardDefinitions) : BorderPane() {
    private class Group(var name: String, var enabled: Boolean, cards: List<CardWeight>) {
        val cards = FXCollections.observableArrayList(cards)
        fun value() = CardGroup(name, enabled, cards.toList())
        override fun toString() = name
    }
    private val groups = ListView<Group>().apply { styleClass.add("list-view-ui") }
    private val table = TableView<CardWeight>().apply {
        styleClass.addAll("table-view-idea", "table-view-idea-tiny", "table-view-idea-upright")
    }
    private val library = TableView<CardDefinition>().apply {
        styleClass.addAll("table-view-idea", "table-view-idea-tiny", "table-view-idea-upright")
    }
    private val useChangeWeight = CheckBox("换牌权重").apply {
        isSelected = initial.changeWeightEnabled; id = "radical-change-weight"
        styleClass.addAll("check-box-ui", "check-box-ui-main")
    }
    private val groupName = TextField().apply {
        promptText = "卡牌组名称"; id = "radical-group-name"
        styleClass.addAll("text-field-ui", "text-field-ui-small")
    }
    private val enabled = CheckBox("启用此卡牌组").apply { styleClass.addAll("check-box-ui", "check-box-ui-main") }
    private val message = Text()
    private var copied = emptyList<CardWeight>()
    private var cutFrom: Group? = null
    private var catalog = CardDefinitions.unavailable("卡库未加载")
    private var closed = false
    private val cardLoad: CompletableFuture<CardDefinitions>

    init {
        id = "radical-settings"
        stylesheets.add(javaClass.getResource("radical-settings.css")!!.toExternalForm())
        groups.id = "radical-groups"
        groups.items.setAll(initial.groups.map { Group(it.name, it.enabled, it.cards) })
        groups.setCellFactory {
            object : ListCell<Group>() {
                override fun updateItem(item: Group?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = if (empty) null else item?.name
                    graphic = if (empty || item == null) null else CheckBox().apply {
                        styleClass.addAll("check-box-ui", "check-box-ui-main")
                        isSelected = item.enabled
                        setOnAction { item.enabled = isSelected; if (groups.selectionModel.selectedItem === item) enabled.isSelected = isSelected }
                    }
                }
            }
        }
        val cardsAvailable = SimpleBooleanProperty(false)
        val importMenu = ContextMenu(
            MenuItem("卡牌组文件").apply { setOnAction { importGroups() } },
            MenuItem("卡组代码").apply {
                disableProperty().bind(cardsAvailable.not())
                setOnAction { importDeck() }
            },
        ).apply { styleClass.add("context-menu-ui") }
        val exportMenu = ContextMenu(
            MenuItem("卡牌组文件").apply { setOnAction { exportGroup() } },
            MenuItem("卡组代码").apply {
                disableProperty().bind(cardsAvailable.not())
                setOnAction {
                    val group = groups.selectionModel.selectedItem ?: return@setOnAction
                    CardGroupDeckCode.encode(group.value(), catalog).onSuccess { code ->
                        Clipboard.getSystemClipboard().setContent(ClipboardContent().apply { putString(code) })
                        message.text = "卡组代码已复制"
                    }.onFailure { message.text = it.message }
                }
            },
        ).apply { styleClass.add("context-menu-ui") }
        val groupTools = HBox().apply {
            alignment = Pos.CENTER; padding = Insets(5.0, 0.0, 0.0, 0.0)
            val buttons = listOf(
                iconButton("新建卡牌组", AddIco("#29b829")) { name("新建卡牌组")?.let { addGroup(CardGroup(it)) } },
                iconButton("删除卡牌组", ClearIco("#e84749")) { groups.selectionModel.selectedItem?.let { groups.items.remove(it) } },
                iconButton("复制卡牌组", CopyIco("main-color")) {
                    groups.selectionModel.selectedItem?.let { group -> name("复制卡牌组")?.let { addGroup(group.value().copy(name = it)) } }
                },
                iconButton("导入卡牌组", ImportIco("#29b829")) {}.apply {
                    setOnAction { importMenu.show(this, Side.BOTTOM, 0.0, 0.0) }
                },
                iconButton("导出卡牌组", ExportIco("main-color")) {}.apply {
                    setOnAction { exportMenu.show(this, Side.BOTTOM, 0.0, 0.0) }
                },
            )
            buttons.forEachIndexed { index, button ->
                if (index > 0) children += Region().apply { maxWidth = 10.0; HBox.setHgrow(this, Priority.ALWAYS) }
                children += button
            }
        }
        val groupPane = VBox(Label("卡牌组列表").apply { styleClass.add("section-title") }, groups, groupTools).apply {
            minWidth = 0.0; padding = Insets(5.0); VBox.setVgrow(groups, Priority.ALWAYS)
        }

        val search = TextField().apply {
            promptText = "搜索卡牌名称或 ID"; id = "radical-card-search"
            styleClass.addAll("text-field-ui", "text-field-ui-small")
        }
        val cards = FXCollections.observableArrayList<CardDefinition>()
        val filtered = FilteredList(cards)
        search.textProperty().addListener { _, _, query ->
            filtered.setPredicate { it.cardId.contains(query, true) || it.name.orEmpty().contains(query, true) }
        }
        library.id = "radical-card-library"
        library.items = filtered
        library.selectionModel.selectionMode = SelectionMode.MULTIPLE
        for ((title, value) in listOf<Pair<String, (CardDefinition) -> String>>(
            "名字" to { it.name.orEmpty() }, "费用" to { it.cost?.toString().orEmpty() }, "ID" to { it.cardId })) {
            library.columns += TableColumn<CardDefinition, String>(title).apply {
                setCellValueFactory { SimpleStringProperty(value(it.value)) }; prefWidth = if (title == "费用") 45.0 else 120.0
            }
        }
        library.placeholder = Text("正在加载卡库…")
        library.columnResizePolicy = TableView.CONSTRAINED_RESIZE_POLICY
        val libraryPane = VBox(library, HBox(search).apply {
            padding = Insets(6.0); HBox.setHgrow(search, Priority.ALWAYS)
        }).apply {
            minWidth = 0.0; VBox.setVgrow(library, Priority.ALWAYS)
        }
        table.id = "radical-card-weights"
        table.isEditable = true
        table.selectionModel.selectionMode = SelectionMode.MULTIPLE
        table.placeholder = Text("从卡库添加卡牌")
        table.columns += TableColumn<CardWeight, String>("#").apply {
            minWidth = 25.0; prefWidth = 25.0; maxWidth = 30.0; isSortable = false
            setCellValueFactory { SimpleStringProperty("") }
            setCellFactory { object : TableCell<CardWeight, String>() {
                override fun updateItem(item: String?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = if (empty) null else (index + 1).toString()
                }
            } }
        }
        column("ID", "支持 % 通配匹配", { it.cardId }) { card, text ->
            if (Regex("[A-Za-z0-9_%]+").matches(text)) card.copy(cardId = text) else null
        }.prefWidth = 110.0
        column("名字", null, { it.name }) { card, text -> card.copy(name = text) }.prefWidth = 90.0
        column("效果类型", null, { it.effect.toString() }).apply { minWidth = 50.0; prefWidth = 50.0 }
        column("费用", null, { card -> catalog.byCardId(card.cardId).firstOrNull()?.cost?.toString().orEmpty() }).apply {
            prefWidth = 40.0; maxWidth = 40.0
        }
        column("打出行为", null, { it.play.joinToString("、").ifEmpty { "自动" } }).prefWidth = 90.0
        column("使用行为", null, { it.power.joinToString("、").ifEmpty { "自动" } }).prefWidth = 90.0
        column("权重", "衡量卡牌价值，影响出牌组合与攻击目标，默认为 1", { it.weight.toString() }, number = true) { card, text ->
            text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { card.copy(weight = it) }
        }
        column("使用权重", "选中的卡牌按此值从大到小出牌，默认为 1", { it.powerWeight.toString() }, number = true) { card, text ->
            text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { card.copy(powerWeight = it) }
        }
        val changeColumn = column("换牌权重", "负值换掉，非负值保留；默认大于 2 费为 -1，否则为 0", { it.changeWeight.toString() }, number = true) { card, text ->
            text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { card.copy(changeWeight = it) }
        }
        changeColumn.isVisible = useChangeWeight.isSelected
        useChangeWeight.selectedProperty().addListener { _, _, selected -> changeColumn.isVisible = selected }
        table.columnResizePolicy = TableView.CONSTRAINED_RESIZE_POLICY
        table.contextMenu = ContextMenu(
            MenuItem("编辑卡牌行为").apply { setOnAction { editBehavior() } },
            MenuItem("复制").apply { setOnAction { copy(false) } },
            MenuItem("剪切").apply { setOnAction { copy(true) } },
            MenuItem("粘贴").apply { setOnAction { paste() } },
            MenuItem("删除").apply { setOnAction { removeCards() } },
        ).apply { styleClass.addAll("context-menu-ui", "context-menu-ui-small") }
        table.setOnKeyPressed { event ->
            when {
                event.isControlDown && event.code == KeyCode.C -> copy(false)
                event.isControlDown && event.code == KeyCode.X -> copy(true)
                event.isControlDown && event.code == KeyCode.V -> paste()
                event.code == KeyCode.DELETE && table.editingCell == null -> removeCards()
                else -> return@setOnKeyPressed
            }
            event.consume()
        }
        groupName.setOnAction { rename() }
        enabled.setOnAction { groups.selectionModel.selectedItem?.enabled = enabled.isSelected; groups.refresh() }
        groups.selectionModel.selectedItemProperty().addListener { _, _, group ->
            table.items = group?.cards ?: FXCollections.observableArrayList()
            groupName.text = group?.name.orEmpty(); enabled.isSelected = group?.enabled == true
            groupName.isDisable = group == null; enabled.isDisable = group == null
        }
        groupName.prefWidth = 150.0
        val details = VBox(
            HBox(10.0, Label("卡牌组名称:"), groupName, button("重命名") { rename() },
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }, enabled).apply {
                padding = Insets(6.0); alignment = Pos.CENTER_LEFT
            }, table,
            HBox(10.0, iconButton("复制选中的卡牌", CopyIco("main-color")) {
                table.items.addAll(table.selectionModel.selectedItems.toList())
            }, Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }, useChangeWeight).apply {
                padding = Insets(6.0, 6.0, 6.0, 0.0); alignment = Pos.CENTER_LEFT
            }, message,
        ).apply { minWidth = 0.0; VBox.setVgrow(table, Priority.ALWAYS); HBox.setHgrow(this, Priority.ALWAYS) }
        message.managedProperty().bind(message.textProperty().isNotEmpty)
        val controls = VBox(10.0,
            VBox(12.0, columnButton(library), columnButton(table, changeColumn)).apply { VBox.setVgrow(this, Priority.ALWAYS) },
            iconButton("添加卡牌到卡牌组", NextIco("#ecebeb")) { addCards() }.apply { styleClass.add("control-btn") },
            iconButton("从卡牌组移除卡牌", NextIco("#ecebeb").apply { rotate = 180.0 }) { removeCards() }.apply { styleClass.add("control-btn") },
            VBox().apply { VBox.setVgrow(this, Priority.ALWAYS) },
        ).apply { padding = Insets(1.0, 5.0, 5.0, 5.0); alignment = Pos.CENTER }
        center = SplitPane(groupPane, libraryPane, HBox(controls, details).apply { minWidth = 0.0 }).apply {
            styleClass.add("split-pane-line")
            setDividerPositions(0.2, 0.55)
        }
        if (groups.items.isNotEmpty()) groups.selectionModel.selectFirst()
        else { groupName.isDisable = true; enabled.isDisable = true }

        cardLoad = CompletableFuture.supplyAsync {
            if (source.availability == CardDefinitions.AvailabilityEnum.UNAVAILABLE) return@supplyAsync source
            val records = source.all
            val byId = records.groupBy { it.cardId }
            val byDbf = records.groupBy { it.dbfId }
            CardDefinitions.querying({ records }, { byId[it].orEmpty() }, { byDbf[it].orEmpty() })
        }
        cardLoad.whenComplete { result: CardDefinitions?, failure: Throwable? ->
            runUI {
                if (closed) return@runUI
                if (failure != null) {
                    library.placeholder = Text("卡库加载失败：${failure.cause?.message ?: failure.message}")
                } else {
                    catalog = checkNotNull(result)
                    cardsAvailable.set(result.availability == CardDefinitions.AvailabilityEnum.AVAILABLE)
                    cards.setAll(result.all)
                    library.placeholder = Text(
                        if (result.availability == CardDefinitions.AvailabilityEnum.UNAVAILABLE) result.reason
                        else "没有匹配的卡牌"
                    )
                    table.refresh()
                }
            }
        }
    }

    fun close() {
        closed = true
        cardLoad.cancel(false)
    }

    fun settings(): RadicalSettings = RadicalSettings(useChangeWeight.isSelected, groups.items.map { it.value() })

    private fun column(title: String, tip: String?, value: (CardWeight) -> String, number: Boolean = false,
                       edit: ((CardWeight, String) -> CardWeight?)? = null): TableColumn<CardWeight, String> {
        val column = TableColumn<CardWeight, String>(title)
        column.minWidth = 25.0
        column.prefWidth = 65.0
        if (number) {
            column.styleClass.add("weight-column")
            column.graphic = HelpIco().apply {
                scaleX = 0.8; scaleY = 0.8
                Tooltip.install(this, Tooltip(tip))
            }
            column.minWidth = if (title == "权重") 50.0 else 75.0
        }
        column.setCellValueFactory { SimpleStringProperty(value(it.value)) }
        if (edit != null) {
            column.setCellFactory {
                (if (number) NumberFieldTableCellUI<CardWeight, String>(DefaultStringConverter())
                else TextFieldTableCellUI<CardWeight, String>(DefaultStringConverter())).apply { tooltip = tip?.let(::Tooltip) }
            }
            column.setOnEditCommit { event ->
                val changed = edit(event.rowValue, event.newValue)
                if (changed == null) { message.text = "$title 输入无效"; table.refresh() }
                else { table.items[event.tablePosition.row] = changed; message.text = "" }
            }
        }
        table.columns += column
        return column
    }

    private fun button(text: String, action: () -> Unit) = Button(text).apply {
        styleClass.addAll("btn-ui", "btn-ui-small")
        setOnAction { action() }
    }
    private fun iconButton(tip: String, icon: Node, action: () -> Unit) = button("", action).apply {
        graphic = icon; tooltip = Tooltip(tip)
    }
    private fun <T> columnButton(view: TableView<T>, changeColumn: TableColumn<T, *>? = null): Button {
        val menu = ContextMenu().apply { styleClass.add("context-menu-ui") }
        view.columns.forEach { column ->
            menu.items += CheckMenuItem(column.text).apply {
                selectedProperty().bindBidirectional(column.visibleProperty())
                if (column === changeColumn) disableProperty().bind(useChangeWeight.selectedProperty().not())
            }
        }
        val icon = SVGPath().apply {
            content = "M0,3.5h3.5V0H0V3.5L0,3.5z M5.3,14h3.5v-3.5H5.3V14L5.3,14z M0,14h3.5v-3.5H0V14L0,14z M0,8.8h3.5V5.3H0V8.8L0,8.8z M5.3,8.8h3.5V5.3H5.3V8.8L5.3,8.8z M10.5,0v3.5H14V0H10.5L10.5,0z M5.3,3.5h3.5V0H5.3V3.5L5.3,3.5z M10.5,8.8H14V5.3h-3.5V8.8L10.5,8.8z M10.5,14H14v-3.5h-3.5V14L10.5,14z"
            styleClass.add("column-settings-icon")
        }
        return iconButton("选择要显示的列", icon) {}.apply {
            setOnAction { menu.show(this, Side.BOTTOM, 0.0, 0.0) }
        }
    }
    private fun Dialog<*>.applyStyle() {
        dialogPane.stylesheets.setAll(this@RadicalSettingsPane.scene?.stylesheets.orEmpty())
        dialogPane.buttonTypes.forEach { type ->
            dialogPane.lookupButton(type).styleClass.addAll("btn-ui", "btn-ui-small")
        }
        if (this is TextInputDialog) editor.styleClass.addAll("text-field-ui", "text-field-ui-small")
    }
    private fun name(title: String): String? {
        val dialog = TextInputDialog().apply {
            this.title = title; headerText = null; contentText = "卡牌组名称"; initOwner(scene?.window)
            applyStyle()
        }
        val name = dialog.showAndWait().orElse(null)?.trim() ?: return null
        if (name.isBlank() || groups.items.any { it.name == name }) { message.text = "卡牌组名称不能为空或重复"; return null }
        return name
    }
    private fun addGroup(group: CardGroup) {
        if (groups.items.any { it.name == group.name }) { message.text = "卡牌组名称已存在：${group.name}"; return }
        groups.items.add(Group(group.name, group.enabled, group.cards)); groups.selectionModel.selectLast()
    }
    private fun rename() {
        val group = groups.selectionModel.selectedItem ?: return
        val value = groupName.text.trim()
        if (value.isBlank() || groups.items.any { it !== group && it.name == value }) { message.text = "卡牌组名称不能为空或重复"; return }
        group.name = value; groups.refresh(); message.text = ""
    }
    private fun addCards() {
        val group = groups.selectionModel.selectedItem ?: run { message.text = "请先选择卡牌组"; return }
        group.cards.addAll(library.selectionModel.selectedItems.map {
            CardWeight(it.cardId, it.name.orEmpty(), changeWeight = if (it.cost == null || it.cost!! > 2) -1.0 else 0.0,
                play = listOfNotNull(RadicalTargets.infer(it.text.orEmpty())))
        })
    }
    private fun removeCards() { table.items.removeAll(table.selectionModel.selectedItems.toList()) }
    private fun copy(cut: Boolean) { copied = table.selectionModel.selectedItems.toList(); cutFrom = if (cut) groups.selectionModel.selectedItem else null }
    private fun paste() {
        val group = groups.selectionModel.selectedItem ?: return
        cutFrom?.cards?.removeAll(copied.toSet()); group.cards.addAll(copied); cutFrom = null
    }
    private fun editBehavior() {
        val card = table.selectionModel.selectedItem ?: return
        val index = table.selectionModel.selectedIndex
        val effect = ComboBox(FXCollections.observableArrayList(EffectEnum.entries)).apply {
            value = card.effect
            styleClass.addAll("combo-box-ui", "combo-box-ui-small", "combo-box-ui-normal")
        }
        fun targets(selected: List<TargetEnum>) = ListView(FXCollections.observableArrayList(TargetEnum.entries)).apply {
            styleClass.add("list-view-ui-hs")
            selectionModel.selectionMode = SelectionMode.MULTIPLE
            selected.forEach { selectionModel.select(it) }; prefHeight = 260.0
        }
        val play = targets(card.play); val power = targets(card.power)
        val dialog = Dialog<ButtonType>().apply {
            title = "${card.name.ifEmpty { card.cardId }} · 卡牌行为"; headerText = null; initOwner(scene?.window)
            dialogPane.content = VBox(10.0, effect, HBox(10.0, VBox(6.0, Text("打出行为"), play), VBox(6.0, Text("使用行为"), power)))
            dialogPane.buttonTypes.addAll(ButtonType.OK, ButtonType.CANCEL)
            applyStyle()
        }
        if (dialog.showAndWait().orElse(null) == ButtonType.OK) table.items[index] = card.copy(
            effect = effect.value, play = play.selectionModel.selectedItems.toList(), power = power.selectionModel.selectedItems.toList())
    }
    private fun chooser() = FileChooser().apply { extensionFilters += FileChooser.ExtensionFilter("卡牌组文件", "*.properties") }
    private fun importDeck() {
        val name = TextField().apply {
            promptText = "卡牌组名称"
            styleClass.addAll("text-field-ui", "text-field-ui-small")
        }
        val code = TextArea().apply {
            promptText = "卡组代码"; prefRowCount = 3; isWrapText = true
            styleClass.addAll("text-area-ui")
        }
        val error = Text().apply { managedProperty().bind(textProperty().isNotEmpty) }
        val confirm = Button("导入").apply { styleClass.addAll("btn-ui", "btn-ui-success") }
        val cancel = Button("取消").apply { styleClass.add("btn-ui") }
        val content = VBox(10.0,
            VBox(5.0, Label("卡牌组名称").apply { labelFor = name }, name),
            VBox(5.0, Label("卡组代码").apply { labelFor = code }, code),
            error,
        )
        val modal = Modal(this, "导入卡组代码", content, confirm, cancel)
        cancel.setOnAction { modal.close() }
        confirm.setOnAction {
            val value = name.text.trim()
            if (value.isBlank() || groups.items.any { it.name == value }) {
                error.text = "卡牌组名称不能为空或重复"
            } else {
                CardGroupDeckCode.decode(code.text, value, catalog).onSuccess {
                    addGroup(it)
                    message.text = ""
                    modal.close()
                }.onFailure { error.text = "导入失败：${it.message}" }
            }
        }
        modal.show()
    }
    private fun importGroups() {
        val files = chooser().showOpenMultipleDialog(scene?.window) ?: return
        for (file in files) {
            val result = runCatching {
                val properties = Properties().apply { file.reader(Charsets.UTF_8).use(::load) }
                if (!properties.containsKey("radical.groups")) throw IllegalArgumentException("文件不包含卡牌组")
                RadicalSettings.parse(properties.stringPropertyNames().associateWith(properties::getProperty)).getOrThrow()
            }
            result.onSuccess { imported -> imported.groups.forEach(::addGroup) }
                .onFailure { message.text = "导入失败：${it.message}" }
        }
    }
    private fun exportGroup() {
        val group = groups.selectionModel.selectedItem ?: return
        val file = chooser().apply { initialFileName = "${group.name}.properties" }.showSaveDialog(scene?.window) ?: return
        runCatching {
            val properties = Properties().apply { putAll(RadicalSettings(groups = listOf(group.value())).values()) }
            file.writer(Charsets.UTF_8).use { properties.store(it, null) }
        }.onSuccess { message.text = "卡牌组已导出" }.onFailure { message.text = "导出失败：${it.message}" }
    }
}
