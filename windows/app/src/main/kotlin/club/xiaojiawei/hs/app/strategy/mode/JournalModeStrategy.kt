package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.app.service.AutomationTask

/**
 * 日志界面
 * @author 肖嘉威
 * @date 2026/10/24
 */
object JournalModeStrategy : ReturnToHubModeStrategy(DesktopPageEnum.JOURNAL) {
    override fun afterEnter(t: Any?, task: AutomationTask) {
        HubModeStrategy.handleTask(task)
        super.afterEnter(t, task)
    }
}
