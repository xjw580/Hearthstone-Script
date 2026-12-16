package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.injection.InjectionFeatureEnum
import club.xiaojiawei.hs.app.injection.InjectionManager


/**
 * 启动游戏
 * @author 肖嘉威
 * @date 2023/7/5 14:38
 */
class InjectedAfterStarter : AbstractStarter() {

    override fun execStart(task: StarterTask) {
        val requirements = InjectionManager.gameRequirements()
        val features = requirements.values.flatten().toSet()
        if (InjectionFeatureEnum.LOG_HOOK in features) {
            InjectionManager.setGameFeature(ConfigEnum.GAME_LOG_LIMIT, true)
            if (!task.execution.isCurrent()) return
            log.info { "已启用炉石内存日志采集" }
        }
        InjectionManager.applyGameRequirements(requirements)
//        if (ConfigEnum.GAME_WINDOW_REDUCTION_FACTOR.service?.getStatus(null) == true) {
//            CSystemDll.INSTANCE.resizeGameWindow(true)
//        }
        task.next()
    }

}
