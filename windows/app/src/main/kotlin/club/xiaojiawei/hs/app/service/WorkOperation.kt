package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.host.OperateEnum

/**
 * 执行 Windows 工作时段结束后的操作
 * @author 肖嘉威
 * @date 2026/12/2 16:44
 */
internal fun OperateEnum.execute(): Boolean = when (this) {
    OperateEnum.OFF_SCREEN -> {
        SystemUtil.offScreen()
        true
    }

    OperateEnum.SLEEP_SYSTEM -> sleepUntilNextWorkPeriod()
    OperateEnum.SHUTDOWN -> SystemUtil.shutdownSystem()
    OperateEnum.LOCK_SCREEN -> SystemUtil.lockScreen()
    OperateEnum.CLOSE_PLATFORM -> {
        GameUtil.killPlatform()
        GameUtil.killLoginPlatform()
        true
    }

    OperateEnum.CLOSE_GAME -> {
        GameUtil.killGame()
        true
    }
}

private fun sleepUntilNextWorkPeriod(): Boolean {
    fun fail(message: String): Boolean {
        log.error { message }
        SystemUtil.messageError(message)
        return false
    }

    if (!CSystemDll.INSTANCE.checkS3Support()) return fail("不支持'S3睡眠'，无法设置定时唤醒")
    if (!CSystemDll.INSTANCE.enableWakeUpTimer()) return fail("启用'允许唤醒定时器'失败，无法设置定时唤醒")
    val nextWakeUpTime = WorkRuleListener.getSecondsUntilNextWorkPeriod()
    if (nextWakeUpTime <= 0) return fail("没有可唤醒时间，无法设置定时唤醒")
    val time = nextWakeUpTime - 60
    if (!CSystemDll.setWakeUpTimer(time.toInt())) return fail("设置定时唤醒失败，定时时间:[$time]秒")
    CSystemDll.INSTANCE.sleepSystem()
    return true
}
