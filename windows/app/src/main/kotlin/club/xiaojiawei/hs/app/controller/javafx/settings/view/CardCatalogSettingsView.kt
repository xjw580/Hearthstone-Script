package club.xiaojiawei.hs.app.controller.javafx.settings.view

import club.xiaojiawei.controls.FilterField
import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.app.component.CardTableView
import javafx.fxml.FXML
import javafx.scene.control.*
import javafx.scene.image.ImageView
import javafx.scene.layout.StackPane

/**
 * 卡牌资料页面注入控件
 * @author 肖嘉威
 * @date 2026/11/12 12:25
 */
abstract class CardCatalogSettingsView {
    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var progressModal: ProgressModal

    @FXML
    protected lateinit var query: FilterField

    @FXML
    protected lateinit var queryField: ComboBox<SearchScopeEnum>

    @FXML
    protected lateinit var fuzzySearch: CheckBox

    @FXML
    protected lateinit var limit: TextField

    @FXML
    protected lateinit var offset: TextField

    @FXML
    protected lateinit var cards: CardTableView

    @FXML
    protected lateinit var columnSettings: Button

    @FXML
    protected lateinit var previousPage: Button

    @FXML
    protected lateinit var nextPage: Button

    @FXML
    protected lateinit var artworkPane: StackPane

    @FXML
    protected lateinit var artworkImage: ImageView

    @FXML
    protected lateinit var artworkStatus: Label

    @FXML
    protected lateinit var cardDetails: TextArea

    @FXML
    protected lateinit var exportSelected: Button

    @FXML
    protected lateinit var exportAll: Button

    @FXML
    protected lateinit var cancelExport: Button

    @FXML
    protected lateinit var overwriteArtwork: CheckBox

    protected enum class SearchScopeEnum(val value: String) {
        NAME("卡牌名"),
        ID("卡牌ID")
    }
}
