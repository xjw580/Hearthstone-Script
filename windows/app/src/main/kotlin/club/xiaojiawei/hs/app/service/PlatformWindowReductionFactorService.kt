package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.consts.SCREEN_SCALE
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.SCREEN_HEIGHT
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.starter.InjectPlatformStarter
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser.SWP_NOMOVE
import com.sun.jna.platform.win32.WinUser.SWP_NOZORDER
import javafx.beans.value.ChangeListener

/**
 * @author 肖嘉威
 * @date 2025/4/1 15:20
 */
object PlatformWindowReductionFactorService : Service<Float>() {
    private val windowChangeListener: ChangeListener<HWND?> by lazy {
        ChangeListener<HWND?> { _, _, newValue ->
            inject()
            if (WorkRuleListener.working) {
                changeWindowSize(newValue)
            }
        }
    }

    private val workingChangeListener: ChangeListener<Boolean> by lazy {
        ChangeListener { _, _, newValue ->
            if (newValue) {
                changeWindowSize(ScriptStatus.platformHWND)
            }
        }
    }

    override fun execStart(): Boolean {
        inject()
        if (WorkRuleListener.working) {
            changeWindowSize(ScriptStatus.platformHWND)
        }
        ScriptStatus.platformHWNDProperty().addListener(windowChangeListener)
        WorkRuleListener.addWorkStatusListener(workingChangeListener)
        return true
    }

    override fun execStop(): Boolean {
        ScriptStatus.platformHWNDProperty().removeListener(windowChangeListener)
        WorkRuleListener.removeWorkStatusListener(workingChangeListener)
        return true
    }

    override fun getStatus(value: Float?): Boolean =
        (value ?: ConfigUtil.getFloat(ConfigEnum.PLATFORM_WINDOW_REDUCTION_FACTOR)) > 0

    private fun inject() {
        InjectPlatformStarter().start()
    }

    private fun changeWindowSize(
        hwnd: HWND?,
        scale: Float = ConfigUtil.getFloat(ConfigEnum.PLATFORM_WINDOW_REDUCTION_FACTOR),
    ) {
        hwnd ?: return
        if (scale < 1) return
        val height = SCREEN_HEIGHT * SCREEN_SCALE / scale
        User32ExDll.INSTANCE.SetWindowPos(
            hwnd,
            null,
            0,
            0,
            height.toInt(),
            height.toInt(),
            SWP_NOZORDER or SWP_NOMOVE,
        )
    }

    override fun execValueChanged(
        oldValue: Float,
        newValue: Float,
    ) {
        changeWindowSize(ScriptStatus.platformHWND, newValue)
    }
}
