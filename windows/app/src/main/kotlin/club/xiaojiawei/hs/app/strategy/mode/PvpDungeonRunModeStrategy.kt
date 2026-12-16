package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy

/**
 * 对决模式
 * @author 肖嘉威
 * @date 2023/7/6 21:15
 */
object PvpDungeonRunModeStrategy : AbstractModeStrategy<Any?>() {
    override fun wantEnter(task: AutomationTask) {
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
    }
}
