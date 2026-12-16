package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.runtime.ScreenModeLog

/**
 * 致命错误
 * @author 肖嘉威
 * @date 2022/12/10 22:35
 */
object FatalErrorModeStrategy : AbstractModeStrategy<Any?>() {

    override fun wantEnter(task: AutomationTask) {
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
        ScreenModeLog.restartingFatal()
        checkPage(task)
        Core.restart()
    }
}
