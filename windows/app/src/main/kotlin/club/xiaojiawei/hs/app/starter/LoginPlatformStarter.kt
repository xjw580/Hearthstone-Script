package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.utils.getBoolean

/**
 * 登录战网
 * @author 肖嘉威
 * @date 2023/10/13 22:24
 */
class LoginPlatformStarter : AbstractStarter() {

    override fun execStart(task: StarterTask) {
        if (ConfigEnum.START_WITHOUT_BATTLE_NET.getBoolean()) {
            task.next()
            return
        }
        if (task.attempt == null) BattleNetAuthService.loginConfigured() else WorkAccountCoordinator.login(task.attempt)
        task.next()
    }

}
