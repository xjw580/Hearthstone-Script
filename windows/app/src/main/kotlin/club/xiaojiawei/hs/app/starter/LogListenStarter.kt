package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.listener.log.GameObservationService
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator

/**
 * 初始化和启动日志监听器
 * @author 肖嘉威
 * @date 2023/9/20 17:22
 */
class LogListenStarter : AbstractStarter() {
    override fun execStart(task: StarterTask) {
        task.attempt?.let(WorkAccountCoordinator::ready)
        if (!task.execution.isCurrent()) return
        task.attempt?.let(WorkAccountCoordinator::checkReady)
        GameObservationService.start()
        task.next()
    }
}
