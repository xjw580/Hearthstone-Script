package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.automation.LoginPageFlow

/**
 * 登录界面
 * @author 肖嘉威
 * @date 2022/11/25 12:27
 */
object LoginModeStrategy : AbstractModeStrategy<Any?>() {

    override fun wantEnter(task: AutomationTask) {
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
        fun checkLogin() = checkPage(task)
        LoginPageFlow.run(
            checkCurrent = ::checkLogin,
            click = { control -> clickPage(control, checkCancelled = ::checkLogin) },
            delay = Thread::sleep,
        )
    }

}
