package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import com.sun.jna.platform.win32.WinDef.HWND
import javafx.beans.value.ChangeListener

/**
 * @author 肖嘉威
 * @date 2026/3/25 17:30
 */
object DisplayMouseTrackService : Service<Boolean>() {
    private val hwndListener: ChangeListener<HWND?> by lazy {
        ChangeListener<HWND?> { _, _, hwnd ->
            syncMouseTrackStatus()
        }
    }
    private val workStatusListener: ChangeListener<Boolean> by lazy {
        ChangeListener<Boolean> { _, _, working ->
            syncMouseTrackStatus(working)
        }
    }

    private fun syncMouseTrackStatus(status: Boolean = ConfigUtil.getBoolean(ConfigEnum.DISPLAY_MOUSE_TRACK)) {
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_MOUSE_TRACK, status)
    }

    override fun execStart(): Boolean {
        ScriptStatus.gameHWNDProperty().addListener(hwndListener)
        WorkRuleListener.addWorkStatusListener(workStatusListener)
        syncMouseTrackStatus()
        return true
    }

    override fun execStop(): Boolean {
        ScriptStatus.gameHWNDProperty().removeListener(hwndListener)
        WorkRuleListener.removeWorkStatusListener(workStatusListener)
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_MOUSE_TRACK, false)
        return true
    }

    override fun getStatus(value: Boolean?): Boolean =
        value ?: ConfigUtil.getBoolean(ConfigEnum.DISPLAY_MOUSE_TRACK)

    override fun execValueChanged(oldValue: Boolean, newValue: Boolean) {
        InjectionManager.setGameFeature(ConfigEnum.DISPLAY_MOUSE_TRACK, newValue)
    }
}
