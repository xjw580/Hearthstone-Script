package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import com.sun.jna.platform.win32.WinDef.HWND
import javafx.beans.value.ChangeListener

/**
 * @author 肖嘉威
 * @date 2025/4/1 15:20
 */
object TopGameWindowService : Service<Boolean>() {
    private val changeListener: ChangeListener<HWND?> by lazy {
        ChangeListener { _, _, newValue ->
            if (WorkRuleListener.working) {
                changeTop(ConfigUtil.getBoolean(ConfigEnum.TOP_GAME_WINDOW))
            }
        }
    }

    private val workingChangeListener: ChangeListener<Boolean> by lazy {
        ChangeListener { _, _, newValue ->
            changeTop(newValue)
        }
    }

    override fun execStart(): Boolean {
        if (WorkRuleListener.working) {
            changeTop(true)
        }
        ScriptStatus.gameHWNDProperty().addListener(changeListener)
        WorkRuleListener.addWorkStatusListener(workingChangeListener)
        return true
    }

    override fun execStop(): Boolean {
        ScriptStatus.gameHWNDProperty().removeListener(changeListener)
        WorkRuleListener.removeWorkStatusListener(workingChangeListener)
        changeTop(false)
        return true
    }

    override fun execValueChanged(
        oldValue: Boolean,
        newValue: Boolean,
    ) {
        changeTop(newValue)
    }

    private fun changeTop(top: Boolean) {
        val gameHWND = ScriptStatus.gameHWND ?: return
        CSystemDll.INSTANCE.topWindow(gameHWND, top)
        CSystemDll.INSTANCE.topWindow(gameHWND, top)
    }

    override fun getStatus(value: Boolean?): Boolean = (value ?: ConfigUtil.getBoolean(ConfigEnum.TOP_GAME_WINDOW))
}