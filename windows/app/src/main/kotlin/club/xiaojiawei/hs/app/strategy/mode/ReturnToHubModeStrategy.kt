package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.app.plugin.DesktopRequestService
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.runtime.ScreenModeLog
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 返回主界面的模式策略
 * @author 肖嘉威
 * @date 2026/11/16 22:19
 */
abstract class ReturnToHubModeStrategy(private val source: DesktopPageEnum) : AbstractModeStrategy<Any?>() {
    override fun wantEnter(task: AutomationTask) = Unit

    protected open fun returnTarget(): DesktopPageEnum =
        checkNotNull(RunModeNavigation.afterEntry(source, RunModeEnum.STANDARD))

    override fun afterEnter(t: Any?, task: AutomationTask) {
        val delay = ModeNavigation.initialDelay(source.shared)
        if (delay > 0) Thread.sleep(delay)
        if (!task.isCurrent() || Mode.currMode != source.mode || Mode.nextMode != null) return
        val target = returnTarget()
        ScreenModeLog.navigatingFrom(source.shared, target.shared)
        task.workTask.watch(DesktopRequestService.returnTo(source, target, task))
    }
}
