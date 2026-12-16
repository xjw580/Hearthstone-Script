package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.hs.app.consts.PROGRAM_NAME
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.kt.ext.runUILater
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.control.ProgressBar
import javafx.scene.text.Text
import java.net.URL
import java.util.*

/**
 * @author 肖嘉威
 * @date 2023/10/14 12:43
 */
class StartupController : Initializable {
    @FXML
    protected lateinit var progressBar: ProgressBar

    @FXML
    protected lateinit var tip: Text

    override fun initialize(url: URL?, resourceBundle: ResourceBundle?) {
        staticProgressBar = progressBar
        tip.text = PROGRAM_NAME + "启动中......"
        timer = Timer().apply {
            scheduleAtFixedRate(object : TimerTask() {
                override fun run() {
                    if (++count >= 100) {
                        cancel()
                    } else {
                        runUILater {
                            progressBar.progress =
                                count.toDouble() / 100
                        }
                    }
                }
            }, 0, 20)
        }
    }

    companion object {
        private var count = 0
        private var staticProgressBar: ProgressBar? = null
        private var timer: Timer? = null

        /**
         * 完成进度条并隐藏此窗口
         */
        fun complete() {
            timer?.cancel()
            staticProgressBar?.progress = 1.0
            WindowUtil.hideStage(WindowEnum.STARTUP)
        }
    }
}