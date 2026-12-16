package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.ownWindow
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.control.CheckBox
import javafx.scene.control.Hyperlink
import javafx.scene.layout.FlowPane
import javafx.scene.layout.StackPane
import javafx.stage.DirectoryChooser
import javafx.stage.FileChooser
import java.net.URL
import java.util.*

/**
 * @author 肖嘉威
 * @date 2023/2/11 17:24
 */
class InitSettingsController : Initializable {

    @FXML
    protected lateinit var chooseDeckPosPane: FlowPane

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var gamePath: Hyperlink

    @FXML
    protected lateinit var platformPath: Hyperlink

    @FXML
    protected lateinit var rootPane: StackPane

    @FXML
    private fun gameClicked() {
        val directoryChooser = DirectoryChooser()
        directoryChooser.title = "选择" + GAME_CN_NAME + "安装路径"
        val file = directoryChooser.showDialog(rootPane.ownWindow())
        if (file != null) {
            gamePath.text = file.absolutePath
        }
    }

    @FXML
    private fun platformClicked() {
        val fileChooser = FileChooser()
        fileChooser.title = "选择" + PLATFORM_CN_NAME + "程序"
        fileChooser.extensionFilters.add(
            FileChooser.ExtensionFilter("程序", "*.exe")
        )
        val chooseFile = fileChooser.showOpenDialog(rootPane.ownWindow())
        if (chooseFile != null) {
            platformPath.text = chooseFile.absolutePath
        }
    }

    @FXML
    private fun apply() {
        if (checkConfiguration()) {
            notificationManager.showSuccess("应用成功", 2)
        }
    }

    @FXML
    private fun save() {
        if (checkConfiguration()) {
            WindowUtil.hideStage(WindowEnum.SETTINGS)
        }
    }

    private fun checkConfiguration(): Boolean {
        var res = true
        if (ConfigExUtil.storePlatformPath(platformPath.text)) {
            ScriptStatus.isValidPlatformProgramPath = true
        } else {
            notificationManager.showError(PLATFORM_CN_NAME + "程序路径不正确,请重新选择", 3)
            initValue()
            res = false
        }
        if (ConfigExUtil.storeGamePath(gamePath.text)) {
            ScriptStatus.isValidGameInstallPath = true
        } else {
            notificationManager.showError(GAME_CN_NAME + "安装路径不正确,请重新选择", 3)
            initValue()
            res = false
        }
        return res
    }

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        initValue()
        addListener()
    }

    private fun addListener() {
    }


    private fun initValue() {
        gamePath.text = ConfigUtil.getString(ConfigEnum.GAME_PATH)
        platformPath.text = ConfigUtil.getString(ConfigEnum.PLATFORM_PATH)
        val deckPosCheckBoxList = mutableListOf<CheckBox>()
        val posList = ConfigExUtil.getChooseDeckPos()
        for (i in 1 until 10) {
            val checkBox = CheckBox(i.toString()).apply {
                styleClass.addAll("check-box-ui", "check-box-ui-main")
                isSelected = posList.contains(i) == true
                selectedProperty().addListener { observable, oldValue, newValue ->
                    ConfigExUtil.storeChooseDeckPos(
                        deckPosCheckBoxList.withIndex()
                            .filter { it.value.isSelected }
                            .map { it.index + 1 }
                    )
                }
            }
            chooseDeckPosPane.children.add(checkBox)
            deckPosCheckBoxList.add(checkBox)
        }
    }

    @FXML
    private fun openGamePath() {
        val path = gamePath.text
        if (path.isNotEmpty()) {
            SystemUtil.openFile(path)
        }
    }

    @FXML
    private fun openPlatformPath() {
        val path = platformPath.text
        if (path.isNotEmpty()) {
            SystemUtil.openFileAndSelect(path)
        }
    }
}