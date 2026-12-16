package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 我的收藏
 * @author 肖嘉威
 * @date 2022/11/25 12:40
 */
object CollectionmanagerModeStrategy : ReturnToHubModeStrategy(DesktopPageEnum.COLLECTION) {

    override fun returnTarget(): DesktopPageEnum = returnTarget(Mode.prevMode)

    internal fun returnTarget(previous: ModeEnum?): DesktopPageEnum =
        checkNotNull(RunModeNavigation.afterEntry(DesktopPageEnum.COLLECTION, RunModeEnum.STANDARD, previous))

    override fun wantEnter(task: AutomationTask) {
        SystemUtil.copyToClipboard(" ")
    }

}
