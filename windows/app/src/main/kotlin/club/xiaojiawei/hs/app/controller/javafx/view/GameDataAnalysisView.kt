package club.xiaojiawei.hs.app.controller.javafx.view

import club.xiaojiawei.controls.Switch
import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.replay.ReplayFrame
import club.xiaojiawei.hs.replay.ReplayGame
import club.xiaojiawei.hs.replay.ReplayGameSource
import javafx.fxml.FXML
import javafx.scene.canvas.Canvas
import javafx.scene.control.*
import javafx.scene.image.ImageView
import javafx.scene.layout.HBox
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox

/**
 * 对局分析页面注入控件
 * @author 肖嘉威
 * @date 2026/11/12 12:25
 */
abstract class GameDataAnalysisView {
    @FXML
    protected lateinit var phoneProgress: ProgressModal

    @FXML
    protected lateinit var rootPane: VBox

    @FXML
    protected lateinit var boardPane: StackPane

    @FXML
    protected lateinit var statusLabel: Label

    @FXML
    protected lateinit var sourceLabel: Label

    @FXML
    protected lateinit var inputField: TextField

    @FXML
    protected lateinit var outputField: TextField

    @FXML
    protected lateinit var filterField: TextField

    @FXML
    protected lateinit var detailsArea: TextArea

    @FXML
    protected lateinit var detailsPane: VBox

    @FXML
    protected lateinit var detailsToggle: ToggleButton

    @FXML
    protected lateinit var selectedArtwork: ImageView

    @FXML
    protected lateinit var selectedName: Label

    @FXML
    protected lateinit var cardDescription: TextArea

    @FXML
    protected lateinit var warCanvas: Canvas

    @FXML
    protected lateinit var analysisSwitch: Switch

    @FXML
    protected lateinit var liveMode: ToggleButton

    @FXML
    protected lateinit var replayMode: ToggleButton

    @FXML
    protected lateinit var liveControls: HBox

    @FXML
    protected lateinit var replayControls: VBox

    @FXML
    protected lateinit var gameChoice: ComboBox<ReplaySelection>

    @FXML
    protected lateinit var perspectiveChoice: ComboBox<Int>

    @FXML
    protected lateinit var speedChoice: ComboBox<Double>

    @FXML
    protected lateinit var progressSlider: Slider

    @FXML
    protected lateinit var playButton: Button

    @FXML
    protected lateinit var importButton: Button

    @FXML
    protected lateinit var stopButton: Button

    @FXML
    protected lateinit var positionLabel: Label

    @FXML
    protected lateinit var historyList: ListView<ReplayFrame>

    @FXML
    protected lateinit var debugToggle: ToggleButton

    @FXML
    protected lateinit var debugContainer: VBox

    @FXML
    protected lateinit var resumeButton: Button

    /**
     * 对局列表中的日志索引或内存时间轴。
     */
    protected data class ReplaySelection(val source: ReplayGameSource? = null, val game: ReplayGame? = null) {
        override fun toString(): String = source?.toString() ?: game.toString()
    }
}
