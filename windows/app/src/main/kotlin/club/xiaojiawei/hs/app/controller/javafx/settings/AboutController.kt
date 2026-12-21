package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.consts.CHANNEL_IMG_NAME
import club.xiaojiawei.hs.app.consts.DONATE_IMG_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.utils.MessageDigestUtil.calcSHA256
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.getString
import club.xiaojiawei.hs.app.utils.putString
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.Pane
import java.net.URL
import java.util.*

/**
 * @author 肖嘉威
 * @date 2023/10/14 12:43
 */
class AboutController : Initializable {

    private var iconClicks = 0
    private var lastIconClick = 0L

    @FXML
    protected lateinit var joinChannelImageView: ImageView

    @FXML
    protected lateinit var donateImageView: ImageView

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    protected lateinit var projectIco: ImageView

    @FXML
    protected lateinit var rootPane: Pane

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        projectIco.image = Image("file:" + SystemUtil.getProgramIconFile().absolutePath)
        val donateFile = SystemUtil.getResourcesImgFile(DONATE_IMG_NAME)
        if (donateFile.calcSHA256() == "a17812effaa66a8864387291a1c4cbdd1c0d49b5a2d17d7fe762da8e65674f5e") {
            donateImageView.image = Image("file:" + donateFile.absolutePath)
        } else {
            SystemUtil.messageError("当前软件已被非法修改")
            return
        }
        val channelFile = SystemUtil.getResourcesImgFile(CHANNEL_IMG_NAME)
        if (channelFile.calcSHA256() == "51134c1e423a899eff519b2c20d0e235cd209b8950ef3c163131a46a365e582d") {
            joinChannelImageView.image = Image("file:" + channelFile.absolutePath)
        } else {
            SystemUtil.messageError("当前软件已被非法修改")
            return
        }
    }

    @FXML
    private fun openAndroidPromotion() {
        WindowUtil.showStage(WindowEnum.ANDROID_PROMOTION, rootPane.scene.window)
    }

    @FXML
    private fun unlockDeveloperOptions(event: MouseEvent) {
        if (event.button != MouseButton.PRIMARY ||
            ConfigEnum.DEVELOPER_OPTIONS_UNLOCKED_VERSION.getString() == BuildInfo.VERSION
        ) return
        val now = System.nanoTime()
        iconClicks = if (iconClicks > 0 && now - lastIconClick <= 2_000_000_000L) iconClicks + 1 else 1
        lastIconClick = now
        if (iconClicks != 3) return

        iconClicks = 0
        ConfigEnum.DEVELOPER_OPTIONS_UNLOCKED_VERSION.putString(BuildInfo.VERSION)
        (WindowUtil.getController(WindowEnum.SETTINGS) as? SettingsController)?.refreshDeveloperTab()
        notificationManager.showInfo("开发者选项已启用", 5)
    }

}
