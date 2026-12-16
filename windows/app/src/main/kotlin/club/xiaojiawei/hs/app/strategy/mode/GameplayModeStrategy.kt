package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.runtime.ScreenModeLog

/**
 * 游戏界面
 *
 * @author 肖嘉威
 * @date 2022/11/25 12:43
 */
object GameplayModeStrategy : AbstractModeStrategy<Any?>() {

    override fun wantEnter(task: AutomationTask) {
    }

    override fun afterEnter(t: Any?, task: AutomationTask) {
        ScreenModeLog.enteredGameplay(Mode.prevMode?.name)
        if (ConfigUtil.getBoolean(ConfigEnum.AUTO_OPEN_GAME_ANALYSIS)) {
            runUI {
                if (task.isCurrent()) {
                    WindowUtil.showStage(WindowEnum.GAME_DATA_ANALYSIS)
                }
            }
        }
    }

}
