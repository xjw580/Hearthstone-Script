package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy

/**
 * 准备界面
 * @author 肖嘉威
 * @date 2023/7/6 16:28
 */
object StartupModeStrategy : AbstractModeStrategy<Any?>() {
    override fun wantEnter(task: AutomationTask) {
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
    }
}
