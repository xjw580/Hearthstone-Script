package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import com.sun.jna.platform.win32.WinDef.HWND
import javafx.beans.value.ChangeListener

/**
 * @author 肖嘉威
 * @date 2025/4/1 15:20
 */
object GameWindowOpacityService : Service<Int>() {
    private val windowChangeListener: ChangeListener<HWND?> by lazy {
        ChangeListener { _, _, newValue ->
            if (WorkRuleListener.working) {
                changeOpacity(ConfigUtil.getInt(ConfigEnum.GAME_WINDOW_OPACITY))
            }
        }
    }

    private val workingChangeListener: ChangeListener<Boolean> by lazy {
        ChangeListener { _, _, newValue ->
            if (newValue) {
                changeOpacity(ConfigUtil.getInt(ConfigEnum.GAME_WINDOW_OPACITY))
            } else {
                changeOpacity(255)
            }
        }
    }

    override fun execStart(): Boolean {
        if (WorkRuleListener.working) {
            changeOpacity(ConfigUtil.getInt(ConfigEnum.GAME_WINDOW_OPACITY))
        }
        ScriptStatus.gameHWNDProperty().addListener(windowChangeListener)
        WorkRuleListener.addWorkStatusListener(workingChangeListener)
        return true
    }

    override fun execStop(): Boolean {
        ScriptStatus.gameHWNDProperty().removeListener(windowChangeListener)
        WorkRuleListener.removeWorkStatusListener(workingChangeListener)
        changeOpacity(ConfigEnum.GAME_WINDOW_OPACITY.defaultValue.toInt())
        return true
    }

    override fun getStatus(value: Int?): Boolean = (value ?: ConfigUtil.getInt(ConfigEnum.GAME_WINDOW_OPACITY)) < 255

    override fun execValueChanged(
        oldValue: Int,
        newValue: Int,
    ) {
        changeOpacity(newValue)
    }

    private fun changeOpacity(opacity: Int) {
        SystemUtil.changeWindowOpacity(ScriptStatus.gameHWND, opacity)
    }
}


fun main() {
    while (true){
        SystemUtil.changeWindowOpacity(GameUtil.findGameHWND(), 6)
        SystemUtil.changeWindowOpacity(GameUtil.findLoginPlatformHWND(), 6)
        SystemUtil.changeWindowOpacity(GameUtil.findPlatformHWND(), 10)
        Thread.sleep(1000)
    }
}
