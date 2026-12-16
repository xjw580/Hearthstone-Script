package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.common.util.isTrue
import com.sun.jna.platform.win32.User32
import javafx.beans.value.ChangeListener

/**
 * @author 肖嘉威
 * @date 2025/3/24 17:21
 */
object UpdateGameWindowService : Service<Boolean>() {
    override val isRunning: Boolean
        get() {
            return thread?.isAlive == true
        }

    private var thread: Thread? = null

    private val workingChangeListener: ChangeListener<Boolean> by lazy {
        ChangeListener { _, _, working ->
            CSystemDll.INSTANCE.limitWindowResize(
                ScriptStatus.gameHWND,
                working && !ConfigUtil.getBoolean(ConfigEnum.UPDATE_GAME_WINDOW)
            )
        }
    }

    override fun execStart(): Boolean {
        WorkRuleListener.addWorkStatusListener(workingChangeListener)
        CSystemDll.INSTANCE.limitWindowResize(ScriptStatus.gameHWND, false)
        thread =
            Thread({
                while (thread?.isInterrupted == false) {
                    try {
                        Thread.sleep(1000)
                        if (WorkRuleListener.working) {
                            val hwnd = ScriptStatus.gameHWND
                            if (User32.INSTANCE.IsWindow(hwnd) && !User32ExDll.INSTANCE.IsIconic(hwnd)) {
                                GameUtil.updateGameRect(hwnd)
                            }
                        }
                    } catch (e: Exception) {
                        if (e !is InterruptedException) {
                            log.error(e) { "" }
                        }
                    }
                }
            }, "Update GameWindow Thread").apply {
                start()
            }
        return true
    }

    override fun execStop(): Boolean {
        WorkRuleListener.removeWorkStatusListener(workingChangeListener)
        CSystemDll.INSTANCE.limitWindowResize(ScriptStatus.gameHWND, WorkRuleListener.working)
        thread?.let {
            it.isAlive.isTrue {
                it.interrupt()
            }
            thread = null
        }
        return true
    }

    override fun getStatus(value: Boolean?): Boolean =
        value?: ConfigUtil.getBoolean(ConfigEnum.UPDATE_GAME_WINDOW)
}
