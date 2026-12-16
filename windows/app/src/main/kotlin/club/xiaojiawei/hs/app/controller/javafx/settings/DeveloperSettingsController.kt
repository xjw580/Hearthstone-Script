package club.xiaojiawei.hs.app.controller.javafx.settings

import ch.qos.logback.classic.Level
import club.xiaojiawei.controls.Modal
import club.xiaojiawei.controls.ico.FailIco
import club.xiaojiawei.controls.ico.FileIco
import club.xiaojiawei.controls.ico.OKIco
import club.xiaojiawei.hs.app.builder.buildInjectStarter
import club.xiaojiawei.hs.app.builder.buildStarter
import club.xiaojiawei.hs.app.catalog.CardDatabaseService
import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.COMMON_CSS_PATH
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.GAME_IMG_NAME
import club.xiaojiawei.hs.app.consts.GAME_MODE_LOG_NAME
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.GAME_WAR_LOG_NAME
import club.xiaojiawei.hs.app.consts.LIB_HS_BASE_FILE
import club.xiaojiawei.hs.app.consts.LIB_HS_FILE
import club.xiaojiawei.hs.app.consts.LOG_PATH
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_IMG_NAME
import club.xiaojiawei.hs.app.controller.javafx.settings.view.DeveloperSettingsView
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.GameCaptureModeEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.starter.AbstractStarter
import club.xiaojiawei.hs.app.starter.InjectGameStarter
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.LoadingScreenLogUtil
import club.xiaojiawei.hs.app.utils.PowerLogExport
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.app.utils.toHWND
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.common.util.isTrue
import club.xiaojiawei.kt.ext.runUILater
import javafx.event.ActionEvent
import javafx.fxml.FXML
import javafx.fxml.FXMLLoader
import javafx.fxml.Initializable
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import javafx.scene.text.Text
import javafx.stage.DirectoryChooser
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import java.io.File
import java.net.URL
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * @author 肖嘉威
 * @date 2025/1/20 22:38
 */
class DeveloperSettingsController : DeveloperSettingsView(), Initializable, StageHook {

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun initValue() {
        wgcHdrToSdrItem.isDisable = gameCaptureModeComboBox.value === GameCaptureModeEnum.HOOK
    }

    private fun addListener() {
        gameCaptureModeComboBox.valueProperty().addListener { _, _, mode ->
            wgcHdrToSdrItem.isDisable = mode == GameCaptureModeEnum.HOOK
        }
        fileLogLevelComboBox.valueProperty().addListener { _, _, level ->
            if (level != null) {
                ScriptStatus.fileLogLevel = Level.toLevel(level).toInt()
            }
        }
        fileLogLevelComboBox.setCellFactory {
            object : ListCell<String?>() {
                override fun updateItem(s: String?, b: Boolean) {
                    super.updateItem(s, b)
                    if (s == null || b) return
                    val level = Level.valueOf(s)
                    if (level == Level.OFF) {
                        text = level.levelStr
                    } else if (level == Level.ERROR) {
                        if (isSelected) {
                            graphic = Label(level.levelStr)
                        } else {
                            graphic = object : Label(level.levelStr) {
                                init {
                                    style = "-fx-text-fill: #ff0000;"
                                }
                            }
                        }
                    } else if (level == Level.WARN) {
                        if (isSelected) {
                            graphic = Label(level.levelStr)
                        } else {
                            graphic = object : Label(level.levelStr) {
                                init {
                                    style = "-fx-text-fill: #ff8000;"
                                }
                            }
                        }
                    } else if (level == Level.INFO) {
                        graphic = object : Label(level.levelStr) {
                            init {
                                style = "-fx-text-fill: #009e00;"
                            }
                        }
                        if (isSelected) {
                            graphic = Label(level.levelStr)
                        } else {
                            graphic = object : Label(level.levelStr) {
                                init {
                                    style = "-fx-text-fill: #009e00;"
                                }
                            }
                        }
                    } else if (level == Level.DEBUG) {
                        if (isSelected) {
                            graphic = Label(level.levelStr)
                        } else {
                            graphic = object : Label(level.levelStr) {
                                init {
                                    style = "-fx-text-fill: #1982fd;"
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        gameIco.image = Image("file:" + SystemUtil.getResourcesImgFile(GAME_IMG_NAME).absolutePath)
        platformIco.image = Image("file:" + SystemUtil.getResourcesImgFile(PLATFORM_IMG_NAME).absolutePath)
        initValue()
        addListener()
        javaClass.getResource("/fxml/settings/captureTools.fxml")?.let { url ->
            FXMLLoader(url).apply {
                setRoot(captureSettings)
                namespace["notifications"] = notificationManager
                load<VBox>()
            }
        }
    }

    @FXML
    private fun openLogFile(actionEvent: ActionEvent?) {
        SystemUtil.openFile(LOG_PATH)
    }

    @FXML
    private fun openConsole(actionEvent: ActionEvent?) {
        if (GameUtil.isAliveOfGame()) {
            CSystemDll.INSTANCE.developer(true)
        } else {
            WindowUtil.createAlert("${GAME_CN_NAME}没有启动", "是否启动", {
                val lastStarer = object : AbstractStarter() {
                    override fun execStart(task: StarterTask) {
                        CSystemDll.INSTANCE.developer(true)
                    }
                }
                buildInjectStarter(lastStarer) { true }.start()
            }, {}, WindowEnum.SETTINGS, "是", "否").show()

        }
    }

    @FXML
    private fun closeConsole(actionEvent: ActionEvent?) {
        CSystemDll.INSTANCE.developer(false)
    }

    @FXML
    private fun captureGameFrame() {
        WindowUtil.buildStage(WindowEnum.GAME_FRAME, createStage = false).apply {
            isIconified = false
            show()
            toFront()
        }
    }

    private var imageView: ImageView? = null

    @FXML
    private fun openGameDataAnalysis(actionEvent: ActionEvent?) {
        WindowUtil.showStage(WindowEnum.GAME_DATA_ANALYSIS, null)
    }

    @FXML
    private fun updateCardDB(actionEvent: ActionEvent) {
        val gameDirectory = ConfigUtil.getString(ConfigEnum.GAME_PATH)
        if (gameDirectory.isBlank()) {
            notificationManager.showError("请先配置炉石传说安装目录", 5)
            return
        }
        cardDBItem.showLoading("正在读取本地客户端卡牌资料…")
        backgroundScope.launch {
            try {
                val result = CardDatabaseService.catalog(refresh = true) { message ->
                    runUILater { cardDBItem.updateLoadingText(message) }
                }.await() ?: error("请先配置炉石传说安装目录")
                runUILater {
                    notificationManager.showSuccess(
                        if (result.updated) "已更新 ${result.cardCount} 张卡牌" else "卡牌数据库已是最新",
                        5
                    )
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                log.error(failure) { "本地卡牌数据库更新失败" }
                runUILater {
                    notificationManager.showError("更新失败：${failure.message}", 8)
                }
            } finally {
                runUILater { cardDBItem.hideLoading() }
            }
        }
    }

    @FXML
    private fun updateCardArtworkIndex() {
        val gameDirectory = ConfigUtil.getString(ConfigEnum.GAME_PATH)
        if (gameDirectory.isBlank()) {
            notificationManager.showError("请先配置炉石传说安装目录", 5)
            return
        }
        cardArtworkIndexItem.showLoading("正在更新卡牌原画索引…")
        backgroundScope.launch {
            try {
                val count = CardDatabaseService.refreshArtwork().await() ?: error("请先配置炉石传说安装目录")
                runUILater {
                    notificationManager.showSuccess("卡牌原画索引已更新，共 $count 张", 5)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                log.error(failure) { "卡牌原画索引更新失败" }
                runUILater {
                    notificationManager.showError("更新失败：${failure.message}", 8)
                }
            } finally {
                runUILater { cardArtworkIndexItem.hideLoading() }
            }
        }
    }

    @FXML
    private fun formatPowerLog() {
        formatLog(GAME_WAR_LOG_NAME) { PowerLogExport.export(it.toPath()).toFile() }
    }

    @FXML
    private fun formatLoadingScreenLog() {
        formatLog(GAME_MODE_LOG_NAME) { LoadingScreenLogUtil.formatLogFile(it.absolutePath, true) }
    }

    private fun formatLog(name: String, exec: (File) -> File?) {
        ScriptStatus.isValidGameInstallPath.isTrue {
            val allLogDir = GameUtil.getAllLogDir()
            val listView = ListView<HBox>().apply {
                styleClass.add("list-view-ui-hs")
                items.addAll(allLogDir.map { f ->
                    HBox(
                        Text(f.name),
                        HBox().apply {
                            HBox.setHgrow(this, Priority.ALWAYS)
                        },
                        Button().apply {
                            styleClass.addAll("btn-ui", "btn-ui-small")
                            graphic = FileIco()
                            contentDisplay = ContentDisplay.RIGHT
                            setOnAction {
                                SystemUtil.openFile(f.absolutePath)
                            }
                        }
                    ).apply {
                        alignment = Pos.CENTER_LEFT
                        padding = Insets(2.0, 0.0, 2.0, 0.0)
                        userData = f
                    }
                })
                sceneProperty().addListener { _, _, newValue ->
                    newValue.stylesheets.add(COMMON_CSS_PATH)
                }
                selectionModel.selectionMode = SelectionMode.MULTIPLE
            }
            val otherLogField = TextField().apply {
                this.styleClass.addAll("text-field-ui", "text-field-ui-small")
            }
            val pane = HBox(
                otherLogField,
                HBox().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                Button("选择其他日志目录").apply {
                    this.styleClass.addAll("btn-ui", "btn-ui-small")
                    setOnAction {
                        val chooser = DirectoryChooser()
                        chooser.title = "选择${GAME_CN_NAME}日志目录"
                        chooser.showDialog(rootPane.scene.window)?.let {
                            otherLogField.text = it.name
                            otherLogField.userData = it
                        }
                    }
                },
            ).apply {
                alignment = Pos.CENTER_LEFT
            }
            val modal = Modal(
                rootPane, "选择要格式化的日志目录",
                VBox(listView, pane).apply {
                    alignment = Pos.TOP_CENTER
                    spacing = 10.0
                },
                {
                    val files =
                        listView.selectionModel.selectedItems.map { it.userData as File }.toMutableList()
                    val otherFile = otherLogField.userData
                    if (otherFile is File) {
                        files.add(otherFile)
                    }
                    if (files.isNotEmpty()) {
                        val progressContext = progressModal.show("格式化${name}]中")
                        go {
                            val stride = 1.0 / files.size
                            var newFile: File? = null
                            val countDownLatch = CountDownLatch(files.size)
                            for (file in files) {
                                EXTRA_THREAD_POOL.submit {
                                    newFile = exec(file)
                                    countDownLatch.countDown()
                                    runUI {
                                        synchronized(DeveloperSettingsController::class.java) {
                                            progressContext.incrementProgress(stride)
                                        }
                                    }
                                }

                            }
                            val res = countDownLatch.await(10, TimeUnit.MINUTES)
                            runUI {
                                progressContext.finish()
                                if (res) {
                                    notificationManager.showSuccess("格式化完成", StackPane(Button("打开").apply {
                                        styleClass.addAll("btn-ui", "btn-ui-small", "btn-ui-normal")
                                        setOnAction {
                                            if (files.size > 1) {
                                                newFile?.let {
                                                    SystemUtil.openFile(it.parentFile.parentFile)
                                                }
                                            } else {
                                                newFile?.let {
                                                    SystemUtil.openFile(it)
                                                }
                                            }
                                        }
                                    }).apply {
                                        style = "-fx-padding:0 0 5 0"
                                    }, 5)
                                } else {
                                    notificationManager.showError("格式化异常", 5)
                                }

                            }
                        }
                    }
                }, {})
            modal.show()
        }.isFalse {
            notificationManager.showError("未配置正确的${GAME_CN_NAME}安装路径", 3)
        }
    }

    @FXML
    private fun checkPermission() {
        SystemUtil.messageInfoOk(
            "${GAME_CN_NAME}: ${GameUtil.getGameProgramPermission().comment}\n${PLATFORM_CN_NAME}: ${GameUtil.getPlatformProgramPermission().comment}",
            hwnd = rootPane.scene.window.toHWND()
        )
    }

    @FXML
    private fun uninstallGame() {
        InjectionManager.uninstallGame()
    }

    @FXML
    private fun injectGame() {
        if (GameUtil.isAliveOfGame()) {
            InjectGameStarter(force = true).start()
        } else {
            Modal(rootPane, "", "${GAME_CN_NAME}未运行", {}).show()
        }
    }

    @FXML
    private fun launchGame() {
        buildStarter {
            platform()
            game()
            injectGame()
        }.start()
    }

    @FXML
    private fun launchPlatform() {
        buildStarter {
            platform()
            injectPlatform()
        }.start()
    }

    @FXML
    private fun checkInjectStatus() {
        val gamePid = CSystemDll.INSTANCE.findProcessId(
            GAME_PROGRAM_NAME,
            true
        )
        val text =
            if (gamePid == 0L) {
                refreshInjectStatusBtn.graphic = null
                "${GAME_CN_NAME}未运行"
            } else if (CSystemDll.INSTANCE.isDllLoadedInProcess(gamePid, LIB_HS_FILE.name)) {
                refreshInjectStatusBtn.graphic = OKIco()
                "${LIB_HS_FILE.name}已注入"
            } else if (CSystemDll.INSTANCE.isDllLoadedInProcess(gamePid, LIB_HS_BASE_FILE.name)) {
                refreshInjectStatusBtn.graphic = OKIco()
                "${LIB_HS_BASE_FILE.name}已注入"
            } else {
                refreshInjectStatusBtn.graphic = FailIco()
                "未注入"
            }
        refreshInjectStatusBtn.tooltip = Tooltip(text)

    }

    override fun onShown() {
        super.onShown()
        checkInjectStatus()
    }
}
