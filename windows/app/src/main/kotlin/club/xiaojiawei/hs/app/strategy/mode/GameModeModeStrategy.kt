package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy

/**
 * 其他
 * @author 肖嘉威
 * @date 2022/11/26 21:44
 */
object GameModeModeStrategy : AbstractModeStrategy<Any?>() {

    @Volatile
    private var entrance: ActionRequest? = null

    @Synchronized
    override fun wantEnter(task: AutomationTask) {
        if (entrance?.completion?.toCompletableFuture()?.isDone == false) return
        entrance = DesktopRequestService.enterFromHub(DesktopPageEnum.GAME_MODE, task)
    }

    @Synchronized
    override fun afterLeave() {
        entrance?.cancel()
        entrance = null
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
        val source = DesktopPageEnum.GAME_MODE
        val target = checkNotNull(RunModeNavigation.afterEntry(source, UnifiedStrategyManager.effectivePlan().mode))
        checkPage(task)
        task.workTask.watch(DesktopRequestService.returnTo(source, target, task))
    }

}
