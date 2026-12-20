package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.injection.AcsdkTraceConfigWriter
import club.xiaojiawei.hs.app.injection.BnAcsdkPreloadStateEnum
import club.xiaojiawei.hs.app.injection.BnAcsdkPreloadStateReader
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.getBoolean

/**
 * @author 肖嘉威
 * @date 2026/3/31 11:02
 */
class InjectPlatformStarter : AbstractStarter() {
    override fun execStart(task: StarterTask) {
        AcsdkTraceConfigWriter.write()
        if (ConfigEnum.START_WITHOUT_BATTLE_NET.getBoolean()) {
            task.next()
            return
        }
        val requirements = InjectionManager.platformRequirements()
        if (requirements.isEmpty()) {
            task.next()
            return
        }
        if (!ConfigEnum.ALLOW_PLATFORM_INJECT.getBoolean()) {
            val text = "已禁用${PLATFORM_CN_NAME}注入，如有需要请到开发者选项中打开"
            if (ConfigEnum.PREVENT_AC.getBoolean()) {
                throw AutomationBlockedException("${text}，无法启用 ACSDK 提前注入")
            }
            SystemUtil.notice(text)
            log.warn { text }
            task.next()
            return
        }
        val processId = BattleNetAuthService.battleNetPid()
        BattleNetAuthService.bind(processId)
        if (ConfigEnum.PREVENT_AC.getBoolean()) {
            awaitAcsdkPreload(processId)
        }
        task.next()
    }

    private fun awaitAcsdkPreload(processId: Int) {
        repeat(100) {
            val status = BnAcsdkPreloadStateReader.read(processId)
            when (status.state) {
                BnAcsdkPreloadStateEnum.READY -> return
                BnAcsdkPreloadStateEnum.FAILED ->
                    throw AutomationBlockedException("ACSDK 提前注入初始化失败，错误码=${status.error}")

                else -> Thread.sleep(100)
            }
        }
        throw AutomationBlockedException("等待 ACSDK 提前注入就绪超时")
    }
}
