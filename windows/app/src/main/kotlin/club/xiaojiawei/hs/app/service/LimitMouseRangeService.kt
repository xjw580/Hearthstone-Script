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
 * @date 2025/4/1 15:20
 */
object LimitMouseRangeService : Service<Boolean>() {
    private val hwndListener: ChangeListener<HWND?> by lazy {
        ChangeListener<HWND?> { _, _, newValue ->
            if (WorkRuleListener.working) {
                InjectionManager.setGameFeature(
                    ConfigEnum.LIMIT_MOUSE_RANGE,
                    ConfigUtil.getBoolean(ConfigEnum.LIMIT_MOUSE_RANGE)
                )
            }
        }
    }
    private val workingListener: ChangeListener<Boolean> by lazy {
        ChangeListener<Boolean> { _, _, newValue ->
            InjectionManager.setGameFeature(ConfigEnum.LIMIT_MOUSE_RANGE, newValue)
        }
    }

    override fun execStart(): Boolean {
        if (WorkRuleListener.working) {
            InjectionManager.setGameFeature(ConfigEnum.LIMIT_MOUSE_RANGE, true)
        }
        ScriptStatus.gameHWNDProperty().addListener(hwndListener)
        WorkRuleListener.addWorkStatusListener(workingListener)
        return true
    }

    override fun execStop(): Boolean {
        ScriptStatus.gameHWNDProperty().removeListener(hwndListener)
        WorkRuleListener.removeWorkStatusListener(workingListener)
        InjectionManager.setGameFeature(ConfigEnum.LIMIT_MOUSE_RANGE, false)
        return true
    }

    override fun getStatus(value: Boolean?): Boolean = (value ?: ConfigUtil.getBoolean(ConfigEnum.LIMIT_MOUSE_RANGE))

    override fun execValueChanged(
        oldValue: Boolean,
        newValue: Boolean,
    ) {
        InjectionManager.setGameFeature(ConfigEnum.LIMIT_MOUSE_RANGE, newValue)
    }
}
