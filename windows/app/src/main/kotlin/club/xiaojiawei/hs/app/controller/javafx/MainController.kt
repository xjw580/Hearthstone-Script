package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.controls.CopyLabel
import club.xiaojiawei.controls.Modal
import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.ico.AbstractIco
import club.xiaojiawei.controls.ico.ClearIco
import club.xiaojiawei.hs.app.appender.ExtraLogAppender
import club.xiaojiawei.hs.app.bean.DownloaderParam
import club.xiaojiawei.hs.app.component.WorkTimeItem
import club.xiaojiawei.hs.app.component.svg.BaconIco
import club.xiaojiawei.hs.app.component.svg.CasualIco
import club.xiaojiawei.hs.app.component.svg.StandardIco
import club.xiaojiawei.hs.app.component.svg.WildIco
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.config.submitExtra
import club.xiaojiawei.hs.app.controller.javafx.view.MainView
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.plugin.StrategyCatalogEntry
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.app.status.GameStatisticsState
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.status.WorkRuleStatus
import club.xiaojiawei.hs.app.update.VersionListener
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.common.util.isTrue
import club.xiaojiawei.hs.host.logging.AppLogCategoryEnum
import club.xiaojiawei.hs.host.logging.AppLogFilter
import club.xiaojiawei.hs.host.logging.AppLogLevelEnum
import club.xiaojiawei.hs.sdk.RunModeEnum
import club.xiaojiawei.kt.dsl.config
import club.xiaojiawei.kt.ext.runUILater
import javafx.animation.RotateTransition
import javafx.animation.Timeline
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.value.ObservableValue
import javafx.collections.ListChangeListener
import javafx.event.ActionEvent
import javafx.fxml.FXML
import javafx.scene.control.*
import javafx.scene.input.ContextMenuEvent
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.StackPane
import javafx.scene.paint.Color
import javafx.scene.shape.Rectangle
import javafx.util.Callback
import javafx.util.Duration
import java.net.URL
import java.time.LocalDate
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * @author 肖嘉威
 * @date 2023/2/21 12:33
 */
class MainController : MainView() {

    private var isNotHoverLog = true
    private var logFilter = ConfigEnum.LOG_VIEW_FILTER.getObject(AppLogFilter::class.java) ?: AppLogFilter()
    private val showLogCategory = SimpleBooleanProperty(false)
    private val showLogLevel = SimpleBooleanProperty(false)
    private val logRefreshQueued = AtomicBoolean()
    private val logRows = mutableMapOf<Long, CopyLabel>()
    private val emptyLogRow = Label()

    private val runModeMap: MutableMap<RunModeEnum, MutableList<StrategyCatalogEntry>> =
        EnumMap(RunModeEnum::class.java)
    private val modeIcons = mapOf<RunModeEnum, () -> AbstractIco>(
        RunModeEnum.STANDARD to ::StandardIco,
        RunModeEnum.WILD to ::WildIco,
        RunModeEnum.CASUAL to ::CasualIco,
        RunModeEnum.BACON to ::BaconIco,
    )
    private val modeCellWithIcons = Callback<ListView<RunModeEnum>, ListCell<RunModeEnum>> { runModeCell(true) }
    private val modeCellWithoutIcons = Callback<ListView<RunModeEnum>, ListCell<RunModeEnum>> { runModeCell(false) }

    private val workRuleChangeId = "main-ui"

    private var initDate = LocalDate.now()

    override fun initialize(
        url: URL?,
        resourceBundle: ResourceBundle?,
    ) {
        versionText.text = "当前版本：" + VersionListener.currentRelease.tagName
        addListener()
        initModeAndDeck()
        reloadWorkRules()
        go {
            while (true) {
                Thread.sleep(30_000)
                if (LocalDate.now() > initDate) {
                    initDate = LocalDate.now()
                    log.info { "新的一天，应用新的工作规则" }
                    reloadWorkRules()
                }
            }
        }

    }

    /**
     * 初始化模式和卡组
     */
    private var syncingSelection = false

    private fun initModeAndDeck() {
        runModeBox.config {
            converter({ value ->
                RunModeEnum.entries.find { it.name == value }
            }) { value ->
                value?.comment.orEmpty()
            }
            addValueListener { _, _, next ->
                if (!syncingSelection) {
                    try {
                        UnifiedStrategyManager.selectMode(next)
                    } catch (failure: Exception) {
                        log.warn { failure.message.orEmpty() }
                    }
                    reloadRunMode()
                }
            }
        }
        deckStrategyBox.config {
            converter { value ->
                value?.displayName.orEmpty()
            }
            addValueListener { _, _, next ->
                if (!syncingSelection && next != null) {
                    deckStrategyBox.isDisable = true
                    UnifiedStrategyManager.select(next).whenComplete { _, failure ->
                        runUI {
                            if (failure != null) {
                                val cause = failure.cause ?: failure
                                notificationManger.showInfo(cause.message ?: "策略选择失败", 4)
                            }
                            reloadRunMode()
                            deckStrategyBox.isDisable = !PauseStatus.isPause
                        }
                    }
                }
            }
        }
        UnifiedStrategyManager.selectedProperty.addListener { _, _, _ -> reloadRunMode() }
        UnifiedStrategyManager.runModeProperty.addListener { _, _, _ -> reloadRunMode() }
        reloadRunMode()
    }

    private fun runModeCell(showIcons: Boolean) = object : ListCell<RunModeEnum>() {
        private val emptyIcon by lazy { Rectangle(24.0, 24.0, Color.TRANSPARENT) }

        init {
            styleClass.add("run-mode-cell")
        }

        override fun updateItem(item: RunModeEnum?, empty: Boolean) {
            super.updateItem(item, empty)
            text = if (empty) null else item?.comment
            graphic = if (showIcons && !empty && item != null) {
                modeIcons[item]?.invoke()?.config { scale(0.7) } ?: emptyIcon
            } else null
        }
    }

    fun reloadRunMode() {
        runUI {
            syncingSelection = true
            try {
                runModeMap.clear()
                for (strategy in UnifiedStrategyManager.strategies) {
                    for (runMode in strategy.runModes) runModeMap.getOrPut(runMode) { arrayListOf() }.add(strategy)
                }
                runModeBox.cellFactory =
                    if (runModeMap.keys.any(modeIcons::containsKey)) modeCellWithIcons else modeCellWithoutIcons
                runModeBox.items.setAll(runModeMap.keys)
                val mode = UnifiedStrategyManager.runModeProperty.get()
                val modeIndex = runModeBox.items.indexOf(mode)
                runModeBox.selectionModel.select(modeIndex)
                deckStrategyBox.items.setAll(runModeMap[mode].orEmpty())
                deckStrategyBox.value =
                    UnifiedStrategyManager.selectedProperty.get()?.takeIf { it in deckStrategyBox.items }
                deckStrategyBox.promptText = "请选择统一策略"
                runModeBox.isDisable = !PauseStatus.isPause
                deckStrategyBox.isDisable = !PauseStatus.isPause
            } finally {
                syncingSelection = false
            }
        }
    }

    private fun scheduleLogRefresh() {
        if (!logRefreshQueued.compareAndSet(false, true)) return
        runUILater {
            logRefreshQueued.set(false)
            refreshLogs()
        }
    }

    private fun refreshLogs() {
        val records = ExtraLogAppender.snapshot()
        val visible = records.filter { logFilter.matches(it.entry.category, it.entry.level) }
        logRows.keys.retainAll(visible.mapTo(hashSetOf()) { it.entry.id })
        val rows = visible.map { record -> logRows.getOrPut(record.entry.id) { logRow(record) } }
        if (rows.isEmpty()) {
            emptyLogRow.text = if (records.isEmpty()) "暂无日志" else "没有符合筛选条件的日志"
            if (logVBox.children.singleOrNull() !== emptyLogRow) logVBox.children.setAll(emptyLogRow)
        } else if (logVBox.children != rows) {
            logVBox.children.setAll(rows)
        }
    }

    private fun logRow(record: ExtraLogAppender.Record) = CopyLabel().apply {
        notificationManager = notificationManger
        style = "-fx-wrap-text: true"
        prefWidthProperty().bind(accordion.widthProperty().subtract(15))
        val entry = record.entry
        textProperty().bind(Bindings.createStringBinding({
            buildString {
                if (showLogCategory.get()) append("[${entry.category.label()}] ")
                if (showLogLevel.get()) append("[${entry.level}] ")
                append(entry.message)
                if (record.error != null) append("，查看脚本日志获取详细错误信息")
            }
        }, showLogCategory, showLogLevel))
        when (entry.level) {
            AppLogLevelEnum.ERROR -> styleClass.add("errorLog")
            AppLogLevelEnum.WARN -> styleClass.add("warnLog")
            else -> Unit
        }
        record.error?.let { tooltip = Tooltip(it) }
    }

    private fun AppLogCategoryEnum.label(): String = when (this) {
        AppLogCategoryEnum.APPLICATION -> "应用"
        AppLogCategoryEnum.ACTION -> "动作"
        AppLogCategoryEnum.PLUGIN -> "插件"
    }

    private fun addListener() {
        WorkRuleStatus.addWorkRuleSettingListener { list, id ->
            reloadWorkRules(id)
        }
        WorkRuleStatus.addWorkRuleSetListener { list, id ->
            reloadWorkRules(id)
        }
        downloadProgress.progressProperty().addListener { _, _, newValue ->
            val progress = newValue.toDouble()
            val downloading = progress > 0.0 && progress < 1.0
            downloadProgress.isVisible = downloading
            downloadProgress.isManaged = downloading
            downloadProgress.tooltip = Tooltip("下载进度：%.1f%%".format(progress * 100))
        }
        ExtraLogAppender.onChanged = ::scheduleLogRefresh
        refreshLogs()

        //        暂停状态监听
        PauseStatus.addChangeListener { _, _, _ ->
            runUI {
                reloadRunMode()
                pauseToggleGroup.selectToggle(if (PauseStatus.isPause) pauseButton else startButton)
            }
        }
//        工作状态监听
        WorkRuleListener.workingProperty.addListener { _, _, working ->
            accordion.expandedPane = if (working) titledPaneLog else titledPaneControl
        }

        //        游戏局数监听
        GameStatisticsState.totalsProperty.addListener { _, _, totals ->
            val summary = totals.summary
            gameCount.text = summary.games.toString()
            val known = summary.wins + summary.losses
            winningPercentage.text = if (known == 0L) "—" else "%.1f%%".format(summary.wins * 100.0 / known)
            gameTime.text = formatTime(summary.observedTime.toMinutes().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            exp.text = summary.experience.toString()
        }
        UnifiedStrategyManager.strategies.addListener(ListChangeListener<StrategyCatalogEntry> { reloadRunMode() })
        //        是否在下载中监听
        VersionListener.downloadingReadOnlyProperty().addListener { observable, oldValue, newValue ->
            runUILater {
                updateBtn.isDisable = newValue
            }
        }
        //        监听日志自动滑到底部
        logVBox
            .heightProperty()
            .addListener { observable: ObservableValue<out Number>, oldValue: Number, newValue: Number ->
                if (isNotHoverLog) {
                    logScrollPane.vvalue = logScrollPane.vmax
                }
            }
        VersionListener.canUpdateReadOnlyProperty().addListener { observable, oldValue, newValue ->
            runUILater {
                flushBtn.isVisible = !newValue
                flushBtn.isManaged = !newValue
                updateBtn.isVisible = newValue
                updateBtn.isManaged = newValue
            }
        }
        val btnPressedStyleClass = "btnPressed"
        pauseToggleGroup
            .selectedToggleProperty()
            .addListener { _, toggle: Toggle?, t1: Toggle? ->
                runUI {
                    if (t1 == null) {
                        if (toggle != null) {
                            pauseToggleGroup.selectToggle(toggle)
                        }
                    } else {
                        startButton.styleClass.remove(btnPressedStyleClass)
                        pauseButton.styleClass.remove(btnPressedStyleClass)
                        if (t1 === startButton) {
                            startIco.color = "gray"
                            pauseIco.color = "black"
                            startButton.styleClass.add(btnPressedStyleClass)
                        } else if (t1 === pauseButton) {
                            pauseIco.color = "gray"
                            startIco.color = "black"
                            pauseButton.styleClass.add(btnPressedStyleClass)
                            val graphic = pauseButton.graphic as AbstractIco
                            graphic.color = "gray"
                        }
                    }
                }
            }
    }

    private fun createLogMenu() = ContextMenu().apply {
        styleClass.add("context-menu-ui")
        items.add(Menu("分类").apply {
            for (category in AppLogCategoryEnum.entries) {
                items.add(logCheckItem(category.label(), category in logFilter.categories) { selected ->
                    val categories = logFilter.categories
                    updateLogFilter(logFilter.copy(categories = if (selected) categories + category else categories - category))
                })
            }
        })
        items.add(Menu("级别").apply {
            for (level in AppLogLevelEnum.entries) {
                items.add(logCheckItem(level.name, level in logFilter.levels) { selected ->
                    val levels = logFilter.levels
                    updateLogFilter(logFilter.copy(levels = if (selected) levels + level else levels - level))
                })
            }
        })
        items.add(Menu("显示").apply {
            items.addAll(
                logCheckItem("分类", showLogCategory.get(), showLogCategory::set),
                logCheckItem("级别", showLogLevel.get(), showLogLevel::set),
            )
        })
        items.addAll(SeparatorMenuItem(), MenuItem("清空", ClearIco()).apply {
            setOnAction {
                ExtraLogAppender.clear()
                refreshLogs()
            }
        })
    }

    private fun logCheckItem(text: String, selected: Boolean, onSelected: (Boolean) -> Unit): CustomMenuItem {
        val checkBox = CheckBox(text).apply {
            isSelected = selected
            isMouseTransparent = true
            isFocusTraversable = false
            isSnapToPixel = false
        }.config { styleMain() }
        return CustomMenuItem(StackPane(checkBox), false).apply {
            setOnAction {
                checkBox.isSelected = !checkBox.isSelected
                onSelected(checkBox.isSelected)
            }
        }
    }

    private fun updateLogFilter(filter: AppLogFilter) {
        logFilter = filter
        runCatching { ConfigEnum.LOG_VIEW_FILTER.putObject(filter) }
            .onFailure { failure ->
                notificationManger.showWarn("无法保存日志筛选", 4)
                log.warn(failure) { "无法保存日志筛选" }
            }
        refreshLogs()
    }

    fun reloadWorkRules(changeId: String? = null) {
        if (changeId == workRuleChangeId) return
        runUI {
            workTimePane.children.clear()
            workRuleSetId.text = ""
            val workRuleSet = WorkRuleStatus.nowWorkRuleSet() ?: return@runUI
            val rules = workRuleSet.getRules()
            workRuleSetId.text = workRuleSet.getName()
            for (rule in rules) {
                workTimePane.children.add(WorkTimeItem(rule, workRuleChangeId))
            }
        }
    }

    @FXML
    private fun flushVersion() {
        val transition = RotateTransition(Duration.millis(1200.0), flushIco)
        transition.fromAngle = 0.0
        transition.toAngle = 360.0
        transition.cycleCount = Timeline.INDEFINITE
        transition.play()
        go {
            runCatching {
                VersionListener.checkVersion()
            }
            transition.stop()
        }
    }

    @FXML
    private fun openAndroidPromotion() {
        WindowUtil.showStage(WindowEnum.ANDROID_PROMOTION, rootPane.scene.window)
    }

    @FXML
    private fun openSettings() {
        WindowUtil.showStage(WindowEnum.SETTINGS, rootPane.scene.window)
    }

    @FXML
    private fun updateVersion() {
        if (VersionListener.canUpdate) {
            downloadProgress.progress
            val release = VersionListener.latestRelease ?: return

            val param = DownloaderParam(0.1) { progress, totalSize, downloadedBytes ->
                runUI {
                    downloadProgress.progress = progress / 100
                }
            }
            VersionListener.asyncDownloadLatestRelease(
                false,
                param,
            ) { path: String? ->
                if (path == null) {
                    runUI {
                        WindowUtil
                            .createAlert(
                                String.format("新版本<%s>下载失败", release.version),
                                "",
                                rootPane.scene.window,
                            ).show()
                    }
                } else {
                    runUI {
                        WindowUtil
                            .createAlert(
                                "新版本[" + release.version + "]下载完毕",
                                "现在更新？",
                                { event: ActionEvent? -> VersionListener.execUpdate(path) },
                                {},
                                rootPane.scene.window,
                            ).show()
                    }
                }
            }
        }
    }

    @FXML
    private fun resetStatistics(event: MouseEvent) {
        if (event.button != MouseButton.PRIMARY) return
        val modal =
            Modal(
                rootPane,
                null,
                "重置统计数据？",
                {
                    runUILater {
                        GameStatisticsState.resetStatistics()
                        gameCount.text = "0"
                        winningPercentage.text = "?"
                        gameTime.text = "0"
                        exp.text = "0"
                        notificationManger.showSuccess("统计数据已重置", 1)
                    }
                },
                {},
            )
        modal.isMaskClosable = true
        modal.show()
    }

    @FXML
    private fun mouseEnteredLog() {
        isNotHoverLog = false
    }

    @FXML
    private fun mouseExitedLog() {
        isNotHoverLog = true
    }

    @FXML
    private fun showLogMenu(event: ContextMenuEvent) {
        createLogMenu().show(logScrollPane.scene.window, event.screenX, event.screenY)
        event.consume()
    }

    @FXML
    private fun openVersionMsg(mouseEvent: MouseEvent?) {
        WindowUtil.showStage(WindowEnum.VERSION_MSG, rootPane.scene.window)
    }

    @FXML
    private fun openStatistics(actionEvent: ActionEvent) {
        WindowUtil.showStage(WindowEnum.STATISTICS, rootPane.scene.window)
    }

    @FXML
    private fun start() {
        log.info { "手动开始" }
        submitExtra {
            PauseStatus.setPauseReturn(false).isTrue {
                runUI {
                    pauseToggleGroup.selectToggle(pauseButton)
                }
            }
        }
    }

    @FXML
    private fun pause() {
        log.info { "手动暂停" }
        submitExtra {
            PauseStatus.setPauseReturn(true).isFalse {
                runUI {
                    pauseToggleGroup.selectToggle(startButton)
                }
            }
        }
    }

    @FXML
    private fun editWorkRules() {
        WindowUtil.showStage(WindowEnum.WORK_RULE_SETTINGS)
    }

    companion object {
        private fun formatTime(time: Int): String {
            val timeStr =
                if (time == 0) {
                    String.format("%d", time)
                } else if (time < 60) {
                    String.format("%dm", time)
                } else if (time < 1440) {
                    if (time % 60 == 0) {
                        String.format("%dh", time / 60)
                    } else {
                        String.format("%dh%dm", time / 60, time % 60)
                    }
                } else {
                    if (time % 1440 == 0) {
                        String.format("%dd", time / 1440)
                    } else {
                        String.format("%dd%dh", time / 1440, time % 1440 / 60)
                    }
                }
            return timeStr
        }
    }

    fun getNotificationManagerInstance(): NotificationManager<Any> = notificationManger
}
