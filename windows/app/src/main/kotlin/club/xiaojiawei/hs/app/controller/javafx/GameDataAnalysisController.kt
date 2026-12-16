package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.hs.app.controller.javafx.view.GameDataAnalysisView

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.core.GameLogSession
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.app.plugin.Adb
import club.xiaojiawei.hs.app.plugin.PhonePowerLogs
import club.xiaojiawei.hs.app.plugin.PhoneMemoryLogs
import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.core.ReplayChannelSource
import club.xiaojiawei.hs.core.MemoryPowerLogReader
import club.xiaojiawei.hs.core.PowerLogTailer
import club.xiaojiawei.hs.app.catalog.CardArtworkService
import club.xiaojiawei.hs.app.catalog.CardCatalog
import club.xiaojiawei.hs.app.catalog.CatalogCard
import club.xiaojiawei.hs.app.consts.GAME_LOG_DIR
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.listener.log.GameObservationService
import club.xiaojiawei.hs.app.plugin.DesktopPluginService
import club.xiaojiawei.hs.app.plugin.GameDebugSession
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameBoardAnimator
import club.xiaojiawei.hs.app.utils.GameDataAnalysisUtil
import club.xiaojiawei.hs.app.utils.GameHistoryBuffer
import club.xiaojiawei.hs.app.utils.GameSnapshotInspector
import club.xiaojiawei.hs.log.EventInterval
import club.xiaojiawei.hs.log.ProtocolEvent
import club.xiaojiawei.hs.replay.*
import javafx.animation.AnimationTimer
import club.xiaojiawei.kt.ext.runUILater
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.control.*
import javafx.scene.image.Image
import javafx.scene.layout.Priority
import javafx.scene.layout.VBox
import javafx.stage.FileChooser
import javafx.util.StringConverter
import java.io.File
import java.net.URL
import java.nio.file.Path
import java.util.*
import java.util.concurrent.*
import kotlin.collections.plus

/**
 * 展示实时日志与录制对局的棋盘、操作记录和实体属性。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GameDataAnalysisController(
    private val findCard: (String) -> CatalogCard? = { id ->
        CardCatalog.default().search(id, CardCatalog.FieldEnum.ID, exact = true, limit = 1).firstOrNull()
    },
    private val beginDebug: () -> CompletionStage<GameDebugSession> = { DesktopPluginService.beginDebug() },
    private val endDebug: () -> CompletionStage<Void> = { DesktopPluginService.endDebug() },
    private val resumeStrategy: () -> Unit = { DesktopPluginService.start() },
    private val findCardByDbf: (Int) -> CatalogCard? = { id -> CardCatalog.default().byDbfIds(listOf(id))[id] },
    private val readReplay: (ReplayGameSource) -> ReplayGame = { ReplayLoader.load(it) },
    private val loadArtwork: (String) -> CompletionStage<ByteArray?> = CardArtworkService::load,
) : GameDataAnalysisView(), Initializable, StageHook {
    private lateinit var debugPanel: GameDebugPane
    private var debugSession: GameDebugSession? = null
    private var debugStarting = false

    private var snapshot: GameSnapshot? = null
    internal val boardAnimator = GameBoardAnimator()
    private var animationPaused = false
    private var localPlayer: Int? = null
    private var artworkCache = mutableMapOf<String, Image?>()
    private var cardHits = emptyList<GameDataAnalysisUtil.CardHit>()
    private val cardMetadata = mutableMapOf<String, CatalogCard?>()
    private val pendingMetadata = mutableSetOf<String>()
    private val failedMetadata = mutableSetOf<String>()
    private var displayedHighlights = emptySet<Int>()
    private var replay: ReplayController? = null
    private var replayTransitionIndex: Int? = null
    private var replayTransitionEnd = -1
    private var liveFrame: GameLogSession.Frame? = null
    private var liveIdentity: LocalPlayerResolver.Resolution? = null
    private val liveHistory = GameHistoryBuffer()
    private var liveReader: AutoCloseable? = null
    private var liveTask: ScheduledFuture<*>? = null
    private var importTask: Future<*>? = null
    private var phoneReplay: Path? = null
    private var importedName = ""
    private var replayRequest = 0L

    private var liveSource = "当前游戏日志"
    private var replaySource = "尚未导入日志"
    private var liveStatus = ""
    private var liveEpoch: Pair<String, Long>? = null
    private var lastSharedVersion: Any? = null
    private var updating = false
    private var closed = false
    private var timerRunning = false
    private var drawPending = false
    private var detailsPending = false
    private var historyPending = false
    private var perspectiveSnapshot: GameSnapshot? = null
    private var displayedReplayPosition: ReplayPosition? = null
    private var followingShared = true
    private val worker = Executors.newScheduledThreadPool(2) { task ->
        Thread(task, "game-viewer").apply { isDaemon = true }
    }

    private val timer = object : AnimationTimer() {
        private var previous = 0L
        private var lastLiveRefresh = 0L
        override fun handle(now: Long) {
            val elapsed = if (previous == 0L) 0.0 else (now - previous) / 1_000_000.0
            previous = now
            if (replayMode.isSelected) {
                advancePlayback(elapsed)
            } else if (analysisSwitch.status) advanceAnimations(elapsed.coerceAtMost(50.0))
            if (now - lastLiveRefresh >= 100_000_000) {
                lastLiveRefresh = now
                if (followingShared) {
                    val frame = GameObservationService.latest?.result?.frame
                    val identity = GameObservationService.localIdentity
                    if (frame?.snapshot?.version != lastSharedVersion || identity != liveIdentity) {
                        lastSharedVersion = frame?.snapshot?.version
                        acceptLive(frame, identity)
                    }
                }
                refreshDebug()
            }
            flushDraw()
        }
    }

    override fun initialize(url: URL?, resources: ResourceBundle?) {
        debugPanel =
            GameDebugPane(onChoiceSelectionChanged = ::draw, onExecutionChanged = ::draw) { decision ->
                val session = debugSession
                if (session == null) "调试会话已结束" else session.submit(decision)
            }
        debugContainer.children.setAll(debugPanel)
        VBox.setVgrow(debugPanel, Priority.ALWAYS)
        debugContainer.visibleProperty().bind(debugToggle.selectedProperty())
        debugContainer.managedProperty().bind(debugContainer.visibleProperty())
        resumeButton.visibleProperty().bind(resumeButton.managedProperty())
        liveMode.toggleGroup.selectedToggleProperty().addListener { _, previous, current ->
            if (current == null) previous?.isSelected = true
        }
        warCanvas.widthProperty().bind(boardPane.widthProperty())
        warCanvas.heightProperty().bind(boardPane.heightProperty())
        warCanvas.widthProperty().addListener { _, _, _ -> draw() }
        warCanvas.heightProperty().addListener { _, _, _ -> draw() }
        inputField.textProperty().addListener { _, _, _ -> outputCardMsg(); draw() }
        debugToggle.selectedProperty().addListener { _, _, _ -> draw() }
        warCanvas.setOnMouseClicked { event ->
            if (debugToggle.isSelected && GameDataAnalysisUtil.endTurnBounds(warCanvas).contains(event.x, event.y)) {
                debugPanel.endTurn()
                return@setOnMouseClicked
            }
            cardHits.asReversed().firstOrNull { it.contains(event.x, event.y) }?.let {
                inputField.text = it.entityId.toString()
                if (debugToggle.isSelected) debugPanel.pickEntity(it.entityId)
                else detailsToggle.isSelected = true
                draw()
            }
        }
        filterField.textProperty().addListener { _, _, _ -> refreshDetails() }
        detailsPane.visibleProperty().bind(detailsToggle.selectedProperty())
        detailsPane.managedProperty().bind(detailsPane.visibleProperty())
        detailsToggle.selectedProperty().addListener { _, _, visible ->
            if (visible) outputCardMsg()
        }
        perspectiveChoice.converter = object : StringConverter<Int>() {
            override fun toString(value: Int?): String = if (value == null || value == 0) "自动视角" else "玩家 $value"
            override fun fromString(value: String): Int? = null
        }
        perspectiveChoice.items.setAll(0)
        perspectiveChoice.selectionModel.selectFirst()
        perspectiveChoice.setOnAction {
            if (!updatingPerspective) {
                replayTransitionIndex = null
                boardAnimator.reset(snapshot); draw(); outputCardMsg()
            }
        }
        speedChoice.items.setAll(0.5, 1.0, 2.0, 4.0)
        speedChoice.value = 1.0
        speedChoice.setOnAction { replay?.speed = speedChoice.value ?: 1.0 }
        gameChoice.valueProperty().addListener { _, _, game -> selectReplay(game) }
        progressSlider.valueProperty().addListener { _, _, value ->
            if (!updating && replayMode.isSelected) {
                replay?.seek(value.toInt())
                showReplay()
            }
        }
        historyList.setCellFactory {
            object : ListCell<ReplayFrame>() {
                init {
                    prefWidthProperty().bind(historyList.widthProperty().subtract(18))
                    maxWidthProperty().bind(prefWidthProperty())
                }

                override fun updateItem(item: ReplayFrame?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = if (empty || item == null) null else {
                        val description = describe(item)
                        if (description.startsWith("第 ")) description else "第 ${item.snapshot.replayTurn ?: "?"} 回合\n$description"
                    }
                    isWrapText = true
                }
            }
        }
        historyList.setOnMouseClicked {
            if (replayMode.isSelected && historyList.selectionModel.selectedIndex >= 0) {
                replay?.let { it.seek(it.game.frames.indexOf(historyList.selectionModel.selectedItem)) }
                showReplay()
            }
        }
        modeChanged()
        refreshDetails()
    }

    @FXML
    private fun modeChanged() {
        if (!liveMode.isSelected && !replayMode.isSelected) liveMode.isSelected = true
        val offline = replayMode.isSelected
        if (offline) stopDebug()
        liveControls.isVisible = !offline
        liveControls.isManaged = !offline
        replayControls.isVisible = offline
        replayControls.isManaged = offline
        if (offline) {
            historyList.items.setAll(replay?.game?.frames.orEmpty().filter { it.description != "状态更新" })
            showReplay()
        } else {
            replay?.pause()
            refreshLiveHistory()
            render(liveFrame, liveIdentity)
        }
        sourceLabel.text = if (offline) replaySource else liveSource
    }

    @FXML
    private fun followLatest() {
        if (!analysisSwitch.status) stopDebug()
        if (analysisSwitch.status && !replayMode.isSelected) {
            render(liveFrame, liveIdentity)
            refreshLiveHistory()
        }
    }

    @FXML
    private fun chooseLiveLog() {
        val file = chooseFile("选择实时 Power.log") ?: return
        startLive(file)
    }

    @FXML
    private fun followPhone() = choosePhone(true)

    @FXML
    private fun followPhoneMemory() {
        phoneRead("查找 ADB 设备", Adb::devices) { devices ->
            val serial = choose("选择已授权的 ADB 设备", devices) ?: return@phoneRead
            val source = PhoneMemoryLogs(serial)
            startPhoneLive(source, "$serial · 内存日志") { source.waiting }
        }
    }

    @FXML
    private fun importPhone() = choosePhone(false)

    private fun choosePhone(live: Boolean) {
        phoneRead("查找 ADB 设备", Adb::devices) { devices ->
            val serial = choose("选择已授权的 ADB 设备", devices) ?: return@phoneRead
            val logs = PhonePowerLogs(serial)
            phoneRead("查找炉石日志", logs::packagesWithLogs) packages@{ packages ->
                val pkg = choose("选择炉石客户端", packages) ?: return@packages
                if (live) {
                    val source = logs.Live(pkg)
                    startPhoneLive(source, "$serial · $pkg")
                } else phoneRead("查找游戏会话", { logs.sessions(pkg) }) sessions@{ sessions ->
                    val directory =
                        if (sessions.isEmpty()) null else choose("选择游戏会话", sessions) ?: return@sessions
                    val path = logs.path(pkg, directory)
                    phoneRead("读取手机 Power.log", { logs.copy(path) }) { file ->
                        importReplay(file, "$serial · $path")
                        phoneReplay = file
                    }
                }
            }
        }
    }

    private fun choose(title: String, choices: List<String>): String? {
        if (choices.isEmpty()) {
            phoneError("$title：没有可用选项")
            return null
        }
        return choices.singleOrNull() ?: ChoiceDialog(choices.first(), choices).apply {
            initOwner(rootPane.scene.window)
            headerText = title
            this.title = title
        }.showAndWait().orElse(null)
    }

    private fun phoneError(message: String) {
        Alert(Alert.AlertType.ERROR, message).apply {
            initOwner(rootPane.scene.window)
            headerText = "读取手机日志失败"
        }.showAndWait()
    }

    private fun <T> phoneRead(title: String, read: () -> T, accept: (T) -> Unit) {
        if (phoneProgress.isShowing) return
        val progress = phoneProgress.show(title)
        worker.submit {
            val result = runCatching(read)
            runUILater {
                progress.finish()
                if (!closed) result.fold(accept) { phoneError(it.localizedMessage ?: it.toString()) }
            }
        }
    }

    private fun startPhoneLive(
        source: ChannelSource, name: String,
        waiting: () -> String = { "等待手机日志" }
    ) {
        stopListening()
        liveSource = name
        liveStatus = "正在读取手机日志"
        liveFrame = null
        liveIdentity = null
        liveEpoch = null
        liveHistory.clear()
        if (!replayMode.isSelected) {
            sourceLabel.text = name
            historyList.items.clear()
            render(null, null)
        }
        val replay = ReplayChannelSource(source)
        val reader = MemoryPowerLogReader(replay, "phone-${System.nanoTime()}")
        liveReader = reader
        stopButton.isDisable = false
        var nextRead = 0L
        liveTask = worker.scheduleWithFixedDelay({
            if (System.nanoTime() < nextRead) return@scheduleWithFixedDelay
            try {
                val result = reader.poll(Int.MAX_VALUE, 256 * 1024)
                val animate = replay.liveBytes
                val pending = waiting()
                if (source is PhoneMemoryLogs) {
                    val delay = when {
                        result.bytesRead == 0 -> 350L
                        result.caughtUp -> 90L
                        else -> 0L
                    }
                    nextRead = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay)
                }
                runUILater {
                    if (!closed && liveReader === reader) {
                        liveStatus = when {
                            result.sourceStatus == MemoryPowerLogReader.SourceStatusEnum.UNAVAILABLE -> pending
                            result.sourceStatus == MemoryPowerLogReader.SourceStatusEnum.WAITING_FOR_GAME -> "等待完整对局开局"
                            animate -> "监听中"
                            else -> "正在读取接入前的日志"
                        }
                        acceptLive(result.frame, result.logIdentity, animate)
                    }
                }
            } catch (failure: Exception) {
                runUILater {
                    if (!closed && liveReader === reader && !replayMode.isSelected)
                        statusLabel.text = "读取手机日志失败：${failure.message}"
                }
            }
        }, 0, if (source is PhoneMemoryLogs) 10 else 100, TimeUnit.MILLISECONDS)
    }

    internal fun startLive(path: Path) {
        stopListening()
        followingShared = false
        liveFrame = null
        liveIdentity = null
        liveHistory.clear()
        liveEpoch = null
        liveSource = path.toString()
        liveStatus = "正在读取"
        val observations = mutableListOf<GameLogSession.Frame>()
        var caughtUp = false
        val reader = PowerLogTailer(path, "viewer-${System.nanoTime()}") { _, frame ->
            if (caughtUp && frame.events.any {
                    it is ProtocolEvent.EntityUpsert ||
                            (it is ProtocolEvent.BlockStarted && it.type in setOf("ATTACK", "PLAY")) ||
                            (it is ProtocolEvent.TagChanged && it.tag in setOf(
                                "ZONE",
                                "DAMAGE",
                                "ARMOR",
                                "ZONE_POSITION",
                                "CONTROLLER"
                            ))
                }) observations += frame
        }
        liveReader = reader
        stopButton.isDisable = false
        if (!replayMode.isSelected) {
            sourceLabel.text = liveSource
            historyList.items.clear()
            render(null, null)
        }
        liveTask = worker.scheduleWithFixedDelay({
            try {
                observations.clear()
                val result = reader.poll(4096, 1024 * 1024)
                val batch = observations.toList()
                val animate = caughtUp
                caughtUp = result.caughtUp
                runUILater {
                    if (!closed && liveReader === reader) {
                        liveStatus = when (result.sourceStatus) {
                            PowerLogTailer.SourceStatusEnum.MISSING -> "等待日志文件"
                            PowerLogTailer.SourceStatusEnum.CATCHING_UP -> "正在读取"
                            PowerLogTailer.SourceStatusEnum.WAITING_FOR_LINE -> "等待完整日志行"
                            PowerLogTailer.SourceStatusEnum.CAUGHT_UP -> "监听中"
                        }
                        acceptLive(result.frame, null, animate, batch)
                    }
                }
            } catch (failure: Exception) {
                runUILater {
                    if (!closed && liveReader === reader) {
                        liveStatus = "读取失败：${failure.message}"
                        if (!replayMode.isSelected) statusLabel.text = liveStatus
                    }
                }
            }
        }, 0, 200, TimeUnit.MILLISECONDS)
    }

    @FXML
    private fun stopListening() {
        stopDebug()
        followingShared = false
        liveTask?.cancel(false)
        liveTask = null
        val reader = liveReader
        liveReader = null
        if (reader != null) Thread.startVirtualThread { reader.close() }
        liveStatus = "已停止"
        stopButton.isDisable = true
        if (!replayMode.isSelected) statusLabel.text = liveStatus
    }

    internal fun acceptLive(
        incoming: GameLogSession.Frame?, identity: LocalPlayerResolver.Resolution?,
        animate: Boolean = true, observations: List<GameLogSession.Frame> = emptyList()
    ) {
        val interval = if (incoming != null && liveFrame != null && observations.isEmpty())
            incoming.history.eventsSince(liveFrame!!.history.cursor) as? EventInterval.Available else null
        val frame = if (incoming != null && interval != null && interval.events.isNotEmpty())
            GameLogSession.Frame(
                incoming.snapshot, interval.events.map { it.protocol }, incoming.parseDiagnostics,
                incoming.stateDiagnostics, incoming.decisionReady, incoming.history
            ) else incoming
        liveFrame = frame
        liveIdentity = identity
        if (frame == null || identity?.observationPlayerId == null || frame.snapshot.syncStatus == SyncStatusEnum.ENDED) stopDebug()
        val epoch = frame?.snapshot?.version?.let { it.sessionId to it.epoch.toLong() }
        if (epoch != liveEpoch) {
            liveEpoch = epoch
            liveHistory.clear()
        }
        if (frame != null && frame.events.isNotEmpty()) {
            val entry = ReplayFrame(
                frame.events.last().record().sequence, 0, frame.snapshot,
                frame.events, frame.parseDiagnostics.map { it.code } + frame.stateDiagnostics.map { it.code })
            if (entry.description != "状态更新" && liveHistory.lastOrNull()?.sourceLine != entry.sourceLine)
                liveHistory.add(entry)
        }
        if (!replayMode.isSelected) {
            if (analysisSwitch.status) render(frame, identity, animate, observations)
            refreshLiveHistory()
        }
        refreshDebug()
    }

    @FXML
    private fun toggleDebug() {
        if (!debugToggle.isSelected) {
            stopDebug(); return
        }
        if (!followingShared || replayMode.isSelected || !analysisSwitch.status || liveIdentity?.playerId == null) {
            debugToggle.isSelected = false
            return
        }
        detailsToggle.isSelected = false
        debugStarting = true
        resumeButton.isManaged = false
        refreshDebug()
        beginDebug().whenComplete { session, failure ->
            runUILater {
                debugStarting = false
                if (failure != null) {
                    debugToggle.isSelected = false
                    statusLabel.text = "无法进入调试：${failure.cause?.message ?: failure.message}"
                } else if (closed || !debugToggle.isSelected) {
                    endDebug()
                } else {
                    debugSession = session
                }
                if (!closed) refreshDebug()
            }
        }
    }

    private fun stopDebug() {
        debugToggle.isSelected = false
        if (debugSession == null) return
        debugSession = null
        resumeButton.isManaged = true
        resumeButton.isDisable = true
        endDebug().whenComplete { _, failure ->
            runUILater {
                if (!closed) {
                    resumeButton.isDisable = failure != null
                    if (failure != null) statusLabel.text = "退出调试失败：${failure.cause?.message ?: failure.message}"
                }
            }
        }
    }

    @FXML
    private fun resumeAutomaticStrategy() {
        resumeStrategy()
        resumeButton.isManaged = false
    }

    internal fun refreshDebug() {
        if (debugSession?.isClosed == true) stopDebug()
        val available = followingShared && !replayMode.isSelected && analysisSwitch.status &&
                liveFrame != null && liveIdentity?.playerId != null
        debugToggle.isDisable = debugStarting || (!available && !debugToggle.isSelected)
        val tip = if (available) "暂停自动策略，手动执行当前对局动作" else "需监听当前游戏、绑定本方身份并跟随最新状态"
        if (debugToggle.tooltip?.text != tip) debugToggle.tooltip = Tooltip(tip)
        if (debugToggle.isSelected) debugPanel.update(
            liveFrame?.snapshot, liveIdentity?.observationPlayerId,
            available && debugSession?.ready == true, debugSession?.feedback.orEmpty(),
            if (debugStarting) "正在等待自动输入退出" else debugSession?.detail.orEmpty()
        )
    }

    private fun refreshLiveHistory() {
        val items = historyList.items
        if (items == liveHistory) return
        val firstRetained = liveHistory.firstOrNull()?.let(items::indexOf) ?: -1
        if (firstRetained >= 0 && items.drop(firstRetained) == liveHistory.take(items.size - firstRetained)) {
            if (firstRetained > 0) items.remove(0, firstRetained)
            items.addAll(liveHistory.drop(items.size))
        } else items.setAll(liveHistory)
        if (items.isNotEmpty()) historyList.scrollTo(items.lastIndex)
    }

    @FXML
    private fun importReplay() {
        val path = chooseFile("导入对局日志") ?: return
        importReplay(path)
    }

    internal fun importReplay(path: Path, name: String = path.toString()) {
        phoneReplay?.toFile()?.delete()
        phoneReplay = null
        importedName = name
        gameChoice.items.clear()
        replay?.pause()
        replay = null
        importTask?.cancel(true)
        val request = ++replayRequest
        if (replayMode.isSelected) {
            historyList.items.clear()
            showReplay()
        }
        importButton.isDisable = true
        replaySource = "正在扫描 ${path.fileName}"
        if (replayMode.isSelected) sourceLabel.text = replaySource
        importTask = worker.submit {
            try {
                val sources = ReplayLoader.scan(path)
                runUILater {
                    if (!closed && request == replayRequest) {
                        importButton.isDisable = false
                        replaySource = if (sources.isEmpty()) "日志中没有可回放的对局" else name
                        if (replayMode.isSelected) sourceLabel.text = replaySource
                        gameChoice.items.setAll(sources.map { ReplaySelection(source = it) })
                        gameChoice.selectionModel.selectFirst()
                    }
                }
            } catch (failure: Exception) {
                runUILater {
                    if (!closed && request == replayRequest) {
                        importButton.isDisable = false
                        replaySource = "扫描失败：${failure.message}"
                        if (replayMode.isSelected) sourceLabel.text = replaySource
                    }
                }
            }
        }
    }

    internal fun loadTimeline(timeline: ReplayTimeline) {
        gameChoice.items.setAll(timeline.games.map { ReplaySelection(game = it) })
        gameChoice.selectionModel.selectFirst()
        if (timeline.games.isEmpty()) {
            replay = null
            if (replayMode.isSelected) showReplay()
        }
    }

    private fun selectReplay(selection: ReplaySelection?) {
        importTask?.cancel(true)
        val request = ++replayRequest
        replay?.pause()
        replay = selection?.game?.let(::ReplayController)?.also { it.speed = speedChoice.value ?: 1.0 }
        if (replayMode.isSelected) {
            historyList.items.setAll(replay?.game?.frames.orEmpty().filter { it.description != "状态更新" })
            showReplay()
        }
        val source = selection?.source ?: return
        replaySource = "正在加载对局 ${source.number} · ${source.path.fileName}"
        if (replayMode.isSelected) sourceLabel.text = replaySource
        importTask = worker.submit {
            val result = runCatching { readReplay(source) }
            runUILater {
                if (!closed && request == replayRequest) {
                    replay = result.getOrNull()?.let(::ReplayController)?.also { it.speed = speedChoice.value ?: 1.0 }
                    replaySource = result.exceptionOrNull()?.let { "加载失败：${it.message}" } ?: importedName
                    if (replayMode.isSelected) {
                        sourceLabel.text = replaySource
                        historyList.items.setAll(replay?.game?.frames.orEmpty().filter { it.description != "状态更新" })
                        showReplay()
                    }
                }
            }
        }
    }

    private fun chooseFile(title: String): Path? = FileChooser().apply {
        this.title = title
        val gamePath = File(ConfigUtil.getString(ConfigEnum.GAME_PATH)).resolve(GAME_LOG_DIR)
        if (gamePath.exists()) {
            initialDirectory = gamePath
        }
        extensionFilters.addAll(
            FileChooser.ExtensionFilter("对局日志", "*.log"),
        )
    }.showOpenDialog(rootPane.scene?.window)?.toPath()

    @FXML
    private fun togglePlayback() {
        replay?.let {
            val oldPosition = it.position
            if (it.playing || ((boardAnimator.running || replayTransitionIndex != null) && !animationPaused)) {
                it.pause(); animationPaused = true
            } else {
                if ((!boardAnimator.running && replayTransitionIndex == null) || it.position < it.game.frames.lastIndex) it.play()
                animationPaused = false
            }
            if (it.position != oldPosition) showReplay()
            playButton.text =
                if (it.playing || ((boardAnimator.running || replayTransitionIndex != null) && !animationPaused)) "暂停" else "播放"
        }
    }

    @FXML
    private fun previousStep() {
        replay?.step(-1); showReplay()
    }

    @FXML
    private fun nextStep() {
        val player = replay ?: return
        val oldPosition = player.position
        player.step(1)
        if (player.position == oldPosition) {
            showReplay(); return
        }
        boardAnimator.reset(snapshot)
        animationPaused = false
        showReplay(animate = true, transitionStart = oldPosition + 1)
    }

    @FXML
    private fun previousTurn() {
        replay?.turn(-1); showReplay()
    }

    @FXML
    private fun nextTurn() {
        replay?.turn(1); showReplay()
    }

    private fun showReplay(animate: Boolean = false, transitionStart: Int? = null) {
        if (!replayMode.isSelected) return
        val player = replay
        val frame = player?.current
        snapshot = frame?.snapshot
        if (animate) {
            replayTransitionIndex = transitionStart ?: player?.position
            replayTransitionEnd = player?.position ?: -1
            feedReplayTransitions()
        } else {
            replayTransitionIndex = null
            boardAnimator.reset(snapshot)
            animationPaused = false
        }
        localPlayer = null
        displayedHighlights = frame?.entityIds.orEmpty()
        updating = true
        progressSlider.max = (player?.game?.frames?.lastIndex ?: 0).coerceAtLeast(1).toDouble()
        progressSlider.value = (player?.position ?: 0).toDouble()
        progressSlider.isDisable = player == null
        updating = false
        playButton.text =
            if (player?.playing == true || ((boardAnimator.running || replayTransitionIndex != null) && !animationPaused)) "暂停" else "播放"
        playButton.isDisable = player == null
        refreshReplayPosition()
        statusLabel.text = frame?.let {
            "${it.snapshot.syncStatus} · ${it.description} · 日志行 ${it.sourceLine}" +
                    if (it.diagnostics.isEmpty()) "" else " · ${it.diagnostics.joinToString()}"
        } ?: "导入 Power.log 开始回放"
        val historyIndex = historyList.items.indexOfLast { it.sourceLine <= (frame?.sourceLine ?: -1) }
        historyList.selectionModel.select(historyIndex)
        historyList.scrollTo(historyIndex)
        detailsPending = true
        draw()
    }

    internal fun render(
        frame: GameLogSession.Frame?, identity: LocalPlayerResolver.Resolution?,
        animate: Boolean = false, observations: List<GameLogSession.Frame> = emptyList()
    ) {
        replayTransitionIndex = null
        snapshot = frame?.snapshot
        if (animate) {
            observations.forEach { boardAnimator.submit(it.snapshot, it.events) }
            boardAnimator.submit(snapshot, frame?.events.orEmpty())
        } else boardAnimator.reset(snapshot)
        displayedHighlights = frame?.events?.filterIsInstance<ProtocolEvent.BlockStarted>()
            ?.flatMap { listOfNotNull(it.entity?.entityId, it.target?.entityId) }?.toSet().orEmpty()
        val currentIdentity = identity?.takeIf { it.version == snapshot?.version }
        localPlayer = currentIdentity?.playerId
        statusLabel.text = snapshot?.let {
            "${it.syncStatus} · 第 ${it.replayTurn ?: "?"} 回合 · ${it.step}" +
                    when {
                        localPlayer != null -> " · 本方玩家 $localPlayer"
                        currentIdentity?.binding() != null || currentIdentity?.diskBinding != null -> " · 本方身份已保留，等待有效观测"
                        else -> " · 本方身份未绑定"
                    } + if (liveStatus.isEmpty()) "" else " · $liveStatus"
        } ?: "暂无日志观测"
        detailsPending = true
        draw()
    }

    private var updatingPerspective = false

    private fun viewPlayer(): Int? = perspectiveChoice.value?.takeIf { it > 0 } ?: localPlayer

    private fun draw() {
        if (closed) return
        drawPending = true
        if (!timerRunning) flushDraw()
    }

    internal fun flushDraw() {
        if (closed) return
        if (detailsPending && (!timerRunning || detailsToggle.isSelected)) outputCardMsg()
        if (historyPending) {
            historyPending = false
            historyList.refresh()
        }
        if (!drawPending) return
        drawPending = false
        val visible = boardAnimator.snapshot
        if (visible !== perspectiveSnapshot) {
            perspectiveSnapshot = visible
            val perspectives = listOf(0) + visible?.let(GameDataAnalysisUtil::playerIds).orEmpty()
            if (perspectiveChoice.items != perspectives) {
                val selected = perspectiveChoice.value?.takeIf { it in perspectives } ?: 0
                updatingPerspective = true
                perspectiveChoice.items.setAll(perspectives)
                perspectiveChoice.value = selected
                updatingPerspective = false
            }
        }
        val choiceSelection = if (debugToggle.isSelected) debugPanel.selectedChoiceIds else null
        val selected = if (choiceSelection == null) GameSnapshotInspector.entity(visible, inputField.text)?.id else null
        cardHits = GameDataAnalysisUtil.draw(
            visible,
            viewPlayer(),
            warCanvas,
            ::artwork,
            selected,
            displayedHighlights,
            ::cardName,
            boardAnimator.scene,
            selectedIds = choiceSelection.orEmpty(),
            endTurnEnabled = if (debugToggle.isSelected) debugPanel.canEndTurn else null,
            cardDescription = ::cardText
        )
    }

    internal fun advanceAnimations(elapsedMillis: Double) {
        val before = boardAnimator.snapshot
        val advanced = boardAnimator.advance(elapsedMillis)
        val fed = if (replayMode.isSelected && !animationPaused) feedReplayTransitions() else false
        if (advanced || fed) {
            if (before !== boardAnimator.snapshot) detailsPending = true
            draw()
        }
    }

    private fun feedReplayTransitions(): Boolean {
        var fed = false
        repeat(32) {
            val index = replayTransitionIndex ?: return fed
            if (boardAnimator.running || animationPaused) return fed
            val frame = replay?.game?.frames?.getOrNull(index)
            if (frame == null || index > replayTransitionEnd) {
                replayTransitionIndex = null
                return fed
            }
            if (!boardAnimator.submit(frame.snapshot, frame.events, catchUp = false)) return fed
            replayTransitionIndex = if (index < replayTransitionEnd) index + 1 else null
            fed = true
        }
        return fed
    }

    internal fun advancePlayback(elapsedMillis: Double) {
        val wasAnimating = boardAnimator.running || replayTransitionIndex != null
        if (!animationPaused) advanceAnimations(elapsedMillis.coerceAtMost(50.0) * (replay?.speed ?: 1.0))
        if (!wasAnimating && replay?.advance(elapsedMillis, maxFrames = 1) == true) showReplay(animate = true)
        refreshReplayPosition()
        val text =
            if (replay?.playing == true || ((boardAnimator.running || replayTransitionIndex != null) && !animationPaused)) "暂停" else "播放"
        if (playButton.text != text) playButton.text = text
    }

    private data class ReplayPosition(
        val elapsedSeconds: Long, val durationSeconds: Long, val turn: Int?, val index: Int, val count: Int
    )

    private fun refreshReplayPosition() {
        val player = replay
        val position = player?.let {
            ReplayPosition(
                it.elapsedMillis / 1000,
                it.durationMillis / 1000,
                snapshot?.replayTurn,
                it.position,
                it.game.frames.size
            )
        }
        if (position == displayedReplayPosition) return
        displayedReplayPosition = position
        fun time(seconds: Long): String {
            return if (seconds >= 3600) "%d:%02d:%02d".format(
                Locale.ROOT,
                seconds / 3600,
                seconds / 60 % 60,
                seconds % 60
            )
            else "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
        }
        positionLabel.text = if (position == null) "尚未导入对局" else
            "${time(position.elapsedSeconds)} / ${time(position.durationSeconds)} · 第 ${position.turn ?: "?"} 回合 · ${position.index + 1} / ${position.count}"
    }

    private fun cardName(entity: EntitySnapshot): String {
        if (entity.cardType == CardTypeEnum.BATTLEGROUND_TRINKET) {
            entity.cardId.takeIf(String::isNotBlank)?.let(::cardInfo)?.name?.takeIf(String::isNotBlank)
                ?.let { return it }
        }
        if (entity.name.isNotBlank() && !entity.name.startsWith("UNKNOWN")) return entity.name
        val id = entity.cardId.takeIf(String::isNotBlank) ?: return "未知卡牌"
        return cardInfo(id)?.name?.takeIf(String::isNotBlank) ?: id
    }

    private fun cardInfo(id: String, lookup: () -> CatalogCard? = { findCard(id) }): CatalogCard? {
        if (!cardMetadata.containsKey(id) && !worker.isShutdown) {
            cardMetadata[id] = null
            pendingMetadata += id
            worker.execute {
                val result = runCatching(lookup)
                runUILater {
                    if (!closed) {
                        pendingMetadata -= id
                        if (result.isFailure) failedMetadata += id
                        cardMetadata[id] = result.getOrNull()
                        detailsPending = true
                        historyPending = true
                        draw()
                    }
                }
            }
        }
        return cardMetadata[id]
    }

    private fun cardText(entity: EntitySnapshot): String {
        val id = entity.cardId.takeIf(String::isNotBlank) ?: return "卡牌身份未公开"
        val metadata = cardInfo(id)
        return plainCardText(
            when {
                id in pendingMetadata -> "正在加载卡牌描述…"
                id in failedMetadata -> "卡牌资料读取失败"
                metadata == null -> "卡库中暂无此卡牌的描述"
                metadata.text.isBlank() -> "该卡牌没有描述"
                else -> metadata.text
            }
        )
    }

    private fun plainCardText(value: String): String = value
        .replace("[x]", "").replace("\\n", "\n")
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "").replace(Regex("[$#](?=\\d)"), "").trim()

    private fun describe(frame: ReplayFrame): String {
        frame.phaseDescription?.let { return it }
        val action = frame.action ?: return frame.description
        val source = action.entity?.entityId?.let(frame.snapshot.entities::get)?.let(::cardName) ?: "未知实体"
        val target = action.target?.entityId?.let(frame.snapshot.entities::get)?.let(::cardName)
        return when (action.type) {
            "ATTACK" -> "$source 攻击 ${target ?: "未知目标"}"
            "PLAY" -> "打出 $source"
            else -> "$source 发动效果"
        }
    }

    private fun artwork(cardId: String): Image? {
        val cache = artworkCache
        if (!cache.containsKey(cardId)) {
            cache[cardId] = null
            loadArtwork(cardId).thenApply { bytes ->
                bytes?.inputStream()?.use { Image(it, 320.0, 320.0, true, true) }?.takeUnless { it.isError }
            }.whenComplete { image, _ ->
                runUILater {
                    if (!closed && artworkCache === cache) {
                        cache[cardId] = image
                        if (image != null) {
                            detailsPending = true
                            draw()
                        }
                    }
                }
            }
        }
        return cache[cardId]
    }

    private fun refreshDetails() {
        val entity = GameSnapshotInspector.entity(boardAnimator.snapshot, inputField.text)
        selectedName.text = entity?.let(::cardName) ?: "点击棋盘上的卡牌"
        val description = entity?.let(::cardText).orEmpty()
        val trinkets = if (boardAnimator.snapshot?.gameType == "GT_BATTLEGROUNDS" &&
            entity?.cardType == CardTypeEnum.HERO
        ) {
            listOf("小型饰品" to "BACON_FIRST_TRINKET_DATABASE_ID", "大型饰品" to "BACON_SECOND_TRINKET_DATABASE_ID")
                .joinToString("\n\n") { (label, tag) ->
                    val dbfId = entity.intTag(tag)?.takeIf { it > 0 }
                    if (dbfId == null) "$label：未公开" else {
                        val key = "dbf:$dbfId"
                        val info = cardInfo(key) { findCardByDbf(dbfId) }
                        when {
                            key in pendingMetadata -> "$label：正在加载…"
                            key in failedMetadata -> "$label：资料读取失败（$dbfId）"
                            info == null -> "$label：$dbfId"
                            else -> "$label：${info.name}\n${info.text}".trimEnd()
                        }
                    }
                }
        } else ""
        cardDescription.text =
            plainCardText(listOf(description, trinkets).filter(String::isNotBlank).joinToString("\n\n"))
        detailsArea.text = GameSnapshotInspector.details(entity, filterField.text)
        selectedArtwork.image = entity?.cardId?.takeIf(String::isNotBlank)?.let(::artwork)
    }

    @FXML
    private fun outputCardMsg() {
        detailsPending = false
        outputField.text = GameSnapshotInspector.query(boardAnimator.snapshot, inputField.text)
        refreshDetails()
    }

    override fun onShown() {
        timerRunning = true
        draw()
        timer.start()
    }

    override fun onHiding() {
        closed = true
        stopDebug()
        timer.stop()
        timerRunning = false
        drawPending = false
        detailsPending = false
        historyPending = false
        perspectiveSnapshot = null
        replayTransitionIndex = null
        liveHistory.clear()
        historyList.items.clear()
        GameDataAnalysisUtil.clearCache(warCanvas)
        boardAnimator.reset(null)
        replay?.pause()
        importTask?.cancel(true)
        liveTask?.cancel(false)
        liveReader?.let { reader -> Thread.startVirtualThread { reader.close() } }
        liveReader = null
        worker.shutdownNow()
        phoneReplay?.toFile()?.delete()
        artworkCache = mutableMapOf()
    }
}
