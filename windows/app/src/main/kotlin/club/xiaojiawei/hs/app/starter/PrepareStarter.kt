package club.xiaojiawei.hs.app.starter

import ch.qos.logback.classic.Level
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.controller.javafx.MainController
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.common.util.isFalse

/**
 * 发出警告
 * @author 肖嘉威
 * @date 2023/7/6 10:46
 */

class PrepareStarter : AbstractStarter() {

    private fun checkConfig() {
        val notificationManager =
            WindowUtil.getController(WindowEnum.MAIN)?.let {
                it as MainController
                it.getNotificationManagerInstance()
            }
        val closeTime = 10L
        runUI {
            var text = ""
            ConfigUtil.getBoolean(ConfigEnum.ENABLE_MOUSE).isFalse {
                text = "启用鼠标处于关闭状态！！！"
                log.warn { text }
                SystemUtil.notice(text, forceNotify = true)
            }
            ConfigUtil.getBoolean(ConfigEnum.STRATEGY).isFalse {
                text = "执行策略处于关闭状态！！！"
                log.warn { text }
                SystemUtil.notice(text, forceNotify = true)
            }
            if (ConfigExUtil.getFileLogLevel() === Level.OFF) {
                text = "日志处于关闭状态！！！"
                log.warn { text }
                notificationManager?.showWarn(text, "", closeTime)
            }
        }
    }

    private fun checkGameLogMode() {
        val limit = ConfigUtil.getInt(ConfigEnum.GAME_LOG_LIMIT)
        ScriptStatus.gameLogMode = GameLogModeEnum.fromLogLimit(limit)
        log.info { "游戏日志读取模式: ${ScriptStatus.gameLogMode}（GAME_LOG_LIMIT=$limit）" }
    }

    override fun execStart(task: StarterTask) {
        checkGameLogMode()
        if (ScriptStatus.gameLogMode == GameLogModeEnum.MEMORY && !ConfigUtil.getBoolean(ConfigEnum.ALLOW_GAME_INJECT)) {
            val text = "内存日志模式需要启用“开发者设置 → 调试 → 允许注入 → 炉石传说”，然后重新启动脚本"
            throw AutomationBlockedException(text)
        }
        checkConfig()
        task.next()
    }
}
