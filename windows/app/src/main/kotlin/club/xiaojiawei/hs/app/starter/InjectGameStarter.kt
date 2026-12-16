package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil


/**
 * 注入游戏
 * @author 肖嘉威
 * @date 2023/7/5 14:38
 */
class InjectGameStarter(
    val enableDebug: () -> Boolean = { ConfigUtil.getBoolean(ConfigEnum.ENABLE_CONSOLE_HOTKEY) },
    val force: Boolean = false
) :
    AbstractStarter() {

    override fun execStart(task: StarterTask) {
        val mouseControlMode = ConfigExUtil.getMouseControlMode()
        val acHook = ConfigUtil.getBoolean(ConfigEnum.PREVENT_AC)

        log.info { "鼠标控制模式：${mouseControlMode.name}" }
        log.info { "阻止游戏反作弊：$acHook" }
        if (isRequired()) {
            InjectionManager.ensureGameConnected(enableDebug)
        } else {
            log.info { "无需注入" }
        }
        task.next()
    }

    internal fun isRequired(): Boolean =
        force || InjectionManager.gameRequirements().isNotEmpty()

}
