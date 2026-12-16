package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.getBoolean
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import com.sun.jna.platform.win32.User32

/**
 * @author 肖嘉威
 * @date 2026/3/31 11:02
 */
class InjectPlatformStarter : AbstractStarter() {
    override fun execStart(task: StarterTask) {
        if (ConfigEnum.ALLOW_PLATFORM_INJECT.getBoolean()) {
            if (User32.INSTANCE.IsWindow(ScriptStatus.platformHWND)) {
                BattleNetAuthService.bind(BattleNetAuthService.battleNetPid())
            }
        } else {
            val text = "已禁用${PLATFORM_CN_NAME}注入，如有需要请到开发者选项中打开"
            SystemUtil.notice(text)
            log.warn { text }
        }
    }
}
