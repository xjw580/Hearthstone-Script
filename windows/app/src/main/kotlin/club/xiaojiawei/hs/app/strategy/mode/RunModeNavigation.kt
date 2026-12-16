package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.plugin.DesktopPageEnum
import club.xiaojiawei.hs.automation.LobbyGameFlow
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 宿主自动运行支持的模式及其导航界面。
 * @author 肖嘉威
 * @date 2026/11/5 11:15
 */
object RunModeNavigation {
    val supportedModes: Set<RunModeEnum> =
        RunModeEnum.entries.filter { !it.disabled && LobbyGameFlow.page(it) != null }.toSet()

    fun destination(mode: RunModeEnum): ModeEnum = ModeEnum.valueOf(ModeNavigation.destination(mode).mode)

    fun fromHub(mode: RunModeEnum): DesktopPageEnum? =
        ModeNavigation.fromHub(mode)?.let { DesktopPageEnum.valueOf(it.name) }

    fun afterEntry(page: DesktopPageEnum, mode: RunModeEnum, previous: ModeEnum? = null): DesktopPageEnum? =
        ModeNavigation.afterEntry(page.shared, previous?.name, mode)?.let { DesktopPageEnum.valueOf(it.name) }
}
