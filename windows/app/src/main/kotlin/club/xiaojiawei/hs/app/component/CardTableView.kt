package club.xiaojiawei.hs.app.component

import club.xiaojiawei.controls.TableFilterManagerGroup
import club.xiaojiawei.hs.app.bean.SearchCardTableColumnConfig
import club.xiaojiawei.hs.app.catalog.CatalogCard
import club.xiaojiawei.hs.app.catalog.cardSetName
import club.xiaojiawei.hs.app.component.tableview.NoEditTextFieldTableCell
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.kt.dsl.contextMenu
import club.xiaojiawei.kt.ext.runUILater
import javafx.beans.property.ReadOnlyObjectWrapper
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.fxml.FXML
import javafx.fxml.FXMLLoader
import javafx.geometry.Side
import javafx.scene.control.Button
import javafx.scene.control.CheckMenuItem
import javafx.scene.control.SelectionMode
import javafx.scene.control.TableCell
import javafx.scene.control.TableColumn
import javafx.scene.control.TableView
import javafx.util.StringConverter

/**
 * 卡牌资料表：沿用原有表格样式、列筛选和显示列设置，仅展示当前卡库的只读数据。
 * 查询由页面负责；数字列保留数值类型，缺失数值显示“未知”。
 * @author 肖嘉威
 * @date 2026/10/26
 */
class CardTableView @JvmOverloads constructor(
    readColumns: () -> SearchCardTableColumnConfig = ConfigExUtil::getSearchCardTableColumn,
    private val writeColumns: (SearchCardTableColumnConfig) -> Unit = ConfigExUtil::storeSearchCardTableColumn,
) : TableView<CatalogCard>() {
    @FXML
    private lateinit var noCol: TableColumn<CatalogCard, Int>

    @FXML
    private lateinit var cardIdCol: TableColumn<CatalogCard, String>

    @FXML
    private lateinit var nameCol: TableColumn<CatalogCard, String>

    @FXML
    private lateinit var attackCol: TableColumn<CatalogCard, Int?>

    @FXML
    private lateinit var healthCol: TableColumn<CatalogCard, Int?>

    @FXML
    private lateinit var costCol: TableColumn<CatalogCard, Int?>

    @FXML
    private lateinit var textCol: TableColumn<CatalogCard, String>

    @FXML
    private lateinit var typeCol: TableColumn<CatalogCard, String>

    @FXML
    private lateinit var cardSetCol: TableColumn<CatalogCard, String>

    @FXML
    private lateinit var modeCol: TableColumn<CatalogCard, String>

    private val filters = TableFilterManagerGroup<CatalogCard, Any?>()
    private val columnMenu = contextMenu { style() }
    private var currentOffset = 0

    init {
        FXMLLoader(javaClass.getResource("/fxml/component/CardTableView.fxml")).apply {
            setRoot(this@CardTableView)
            setController(this@CardTableView)
            load<Any>()
        }
        initializeTable()
        initializeColumns(readColumns())
    }

    private fun initializeTable() {
        selectionModel.selectionMode = SelectionMode.MULTIPLE
        isEditable = true
        noCol.isSortable = false
        noCol.setCellValueFactory { ReadOnlyObjectWrapper(items.indexOfFirst { card -> card === it.value } + currentOffset + 1) }
        textColumn(cardIdCol) { it.cardId }
        textColumn(nameCol) { it.name }
        numberColumn(attackCol) { it.attack }
        numberColumn(healthCol) { it.health }
        numberColumn(costCol) { it.cost }
        textColumn(textCol) { it.text }
        textColumn(typeCol) { it.type ?: "未知" }
        textColumn(cardSetCol) { it.cardSetName }
        textColumn(modeCol) { card -> card.modes.joinToString(" / ") { it.displayName }.ifEmpty { "未分类" } }
        filters.tableView = this
        filters.isAutoRegisterColFilter = true
    }

    private fun textColumn(column: TableColumn<CatalogCard, String>, value: (CatalogCard) -> String) {
        column.setCellValueFactory { ReadOnlyStringWrapper(value(it.value)) }
        column.setCellFactory {
            NoEditTextFieldTableCell<CatalogCard, String>(object : StringConverter<String>() {
                override fun toString(value: String?): String = value.orEmpty()
                override fun fromString(value: String?): String = value.orEmpty()
            })
        }
    }

    private fun numberColumn(column: TableColumn<CatalogCard, Int?>, value: (CatalogCard) -> Int?) {
        column.isEditable = false
        column.setCellValueFactory { ReadOnlyObjectWrapper(value(it.value)) }
        column.setCellFactory {
            object : TableCell<CatalogCard, Int?>() {
                override fun updateItem(value: Int?, empty: Boolean) {
                    super.updateItem(value, empty)
                    text = if (empty) null else value?.toString() ?: "未知"
                }
            }
        }
    }

    private fun initializeColumns(config: SearchCardTableColumnConfig) {
        val visibility = listOf(
            config.no, config.cardId, config.name, config.attack, config.health,
            config.cost, config.text, config.type, config.cardSet, config.mode
        )
        columns.forEachIndexed { index, column ->
            column.isVisible = visibility[index]
            columnMenu.items += CheckMenuItem(if (column === noCol) "序号" else column.text).apply {
                selectedProperty().bindBidirectional(column.visibleProperty())
            }
            column.visibleProperty().addListener { _, _, _ -> writeColumns(columnConfiguration()) }
        }
    }

    private fun columnConfiguration() = SearchCardTableColumnConfig(
        no = noCol.isVisible, cardId = cardIdCol.isVisible, name = nameCol.isVisible,
        attack = attackCol.isVisible, health = healthCol.isVisible, cost = costCol.isVisible,
        text = textCol.isVisible, type = typeCol.isVisible, cardSet = cardSetCol.isVisible,
        mode = modeCol.isVisible,
    )

    fun bindColumnSettingButton(button: Button) {
        button.setOnAction { columnMenu.show(button, Side.BOTTOM, 0.0, 0.0) }
    }

    /** 每次数据库查询替换整批数据，清除上一批的列筛选条件。 */
    fun setCards(found: List<CatalogCard>, offset: Int) {
        currentOffset = offset
        filters.resetFilter()
        filters.setAll(found)
        // 筛选组件会在下一次 FX 调度中回写结果，排序须在该回写完成后应用。
        runUILater {
            sort()
            refresh()
        }
    }
}
