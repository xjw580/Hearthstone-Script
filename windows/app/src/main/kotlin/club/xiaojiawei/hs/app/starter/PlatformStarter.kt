package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.config.LAUNCH_PROGRAM_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.getBoolean
import java.util.concurrent.TimeUnit

/**
 * 启动战网
 * @author 肖嘉威
 * @date 2023/7/5 14:39
 */
class PlatformStarter : AbstractStarter() {

    override fun execStart(task: StarterTask) {
        if (ConfigEnum.START_WITHOUT_BATTLE_NET.getBoolean()) {
            task.next()
            return
        }
        if ((task.attempt == null || !WorkAccountCoordinator.accountCheckRequired) && GameUtil.isAliveOfGame()) {
            next(task)
            return
        }
        if (GameUtil.isAliveOfPlatform()) {
            log.info { PLATFORM_CN_NAME + "正在运行" }
        } else {
            log.info { "启动${PLATFORM_CN_NAME}" }
            GameUtil.launchPlatform()
        }

        var startTime = System.currentTimeMillis()
        task.schedule {
            LAUNCH_PROGRAM_THREAD_POOL.scheduleWithFixedDelay(task.execution.runnable {
                if (System.currentTimeMillis() - startTime >= 10 * 1000 && !GameUtil.isAliveOfPlatform()) {
                    startTime = System.currentTimeMillis()
                    GameUtil.killPlatform()
                    if (!task.execution.isCurrent()) return@runnable
                    GameUtil.killLoginPlatform()
                    if (!task.execution.isCurrent()) return@runnable
                    log.info { "${PLATFORM_CN_NAME}可能被关闭，启动中" }
                    GameUtil.launchPlatform()
                }
                next(task)
            }, 1, 50, TimeUnit.MILLISECONDS)
        }
    }

    private fun next(task: StarterTask) {
        if (!task.execution.isCurrent()) return
        if (GameUtil.findPlatformHWND() != null || GameUtil.findLoginPlatformHWND() != null) {
            if (ConfigEnum.PREVENT_ADMIN_LAUNCH_GAME.getBoolean() && GameUtil.getPlatformProgramPermission()
                    .isAdministration()
            ) {
                log.warn { "${PLATFORM_CN_NAME}正在以管理员权限运行" }
            }
        }
        if (task.attempt == null || (!WorkAccountCoordinator.accountCheckRequired && GameUtil.isAliveOfGame()) ||
            GameUtil.findPlatformHWND() != null || GameUtil.findLoginPlatformHWND() != null
        )
            task.next()
    }
}
