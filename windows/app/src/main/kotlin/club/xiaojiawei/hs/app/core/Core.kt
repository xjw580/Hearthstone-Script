package club.xiaojiawei.hs.app.core

import club.xiaojiawei.hs.app.config.CORE_THREAD_POOL
import club.xiaojiawei.hs.app.config.StarterConfig
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.service.execute
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.automation.PowerLogIdleMonitor
import club.xiaojiawei.hs.host.OperateEnum
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 控制脚本的启动
 * @author 肖嘉威
 * @date 2023/7/5 13:15
 */
object Core {
    val powerIdle = PowerLogIdleMonitor()

    private val lock = ReentrantLock()
    val restarting: Boolean get() = WorkAccountCoordinator.transitioning

    fun finishRestart() {
        powerIdle.reset()
    }

    internal fun onPauseChanged(paused: Boolean) {
        if (paused) {
            finishRestart()
            Mode.reset()
            runUI { WindowUtil.getStage(WindowEnum.MAIN)?.show() }
            log.info { "当前处于【暂停】状态" }
        } else {
            WorkRuleListener.checkWork()
            start()
            if (!WorkRuleListener.canWork()) {
                WorkRuleListener.cannotWorkLog()
                runUI {
                    val alert = WindowUtil.createAlert(
                        "当前不在工作时间",
                        "是否睡眠系统(下个可用时间会唤醒系统)",
                        { OperateEnum.SLEEP_SYSTEM.execute() },
                        {},
                        WindowUtil.getStage(WindowEnum.MAIN),
                    )
                    go {
                        Thread.sleep(5_000)
                        runUI { alert.hide() }
                    }
                    alert.show()
                }
            }
            log.info { "当前处于【开始】状态" }
        }
    }

    internal fun onWorkChanged(working: Boolean) {
        if (!working) Mode.stopTask()
        if (ConfigExUtil.getMouseControlMode() === MouseControlModeEnum.DRIVE) {
            if (working) CSystemDll.safeRefreshDriver() else CSystemDll.safeReleaseDriver()
        }
    }

    /**
     * 启动脚本
     */
    fun start(force: Boolean = false) {
        WorkAccountCoordinator.request()
    }

    internal fun launchChain(attempt: Long) {
        val task = WorkAccountCoordinator.task(attempt)
        CORE_THREAD_POOL.execute {
            lock.withLock {
                task.run {
                    if (ScriptStatus.isValidGameInstallPath && ScriptStatus.isValidPlatformProgramPath) {
                        StarterConfig.starter.start(attempt)
                    } else {
                        runUI { WindowUtil.showStage(WindowEnum.SETTINGS, WindowUtil.getStage(WindowEnum.MAIN)) }
                        throw AutomationBlockedException("需要配置" + GAME_CN_NAME + "和" + PLATFORM_CN_NAME + "的路径")
                    }
                }
            }
        }
    }

    /**
     * 重启脚本
     */
    fun restart(sync: Boolean = false) {
        WorkAccountCoordinator.restart(sync)
    }
}
