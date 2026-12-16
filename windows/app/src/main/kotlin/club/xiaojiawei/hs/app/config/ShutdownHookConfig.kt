package club.xiaojiawei.hs.app.config

import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.consts.PROTECT_PATH
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.plugin.ConfirmationTemplates
import club.xiaojiawei.hs.app.utils.LThread
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.app.utils.getBoolean
import club.xiaojiawei.hs.common.util.isTrue

/**
 * @author 肖嘉威
 * @date 2026/2/7 12:02
 */
object ShutdownHookConfig {
    val init by lazy {
        Runtime
            .getRuntime()
            .addShutdownHook(
                LThread(
                    {
                        ConfigEnum.ONLY_RUNTIME_PROTECT.getBoolean().isTrue {
                            CSystemDll.INSTANCE.unprotectDirectory(PROTECT_PATH)
                        }
                        CSystemDll.INSTANCE.removeSystemTray()
                        WindowUtil.saveConfig()
                        ConfirmationTemplates.shared.close()
                        BattleNetAuthService.close()
                        ConfigEnum.UNINSTALL_DLL_AFTER_QUIT_SOFT.getBoolean().isTrue {
                            CSystemDll.INSTANCE.uninstall()
                        }
                        CSystemDll.INSTANCE.capture(false)
                        CSystemDll.INSTANCE.limitMouseRange(false)
                        CSystemDll.INSTANCE.showMouseTrack(false)
                        CSystemDll.INSTANCE.mouseHook(false)
                        CSystemDll.INSTANCE.acHook(false)
                        log.info { "软件已关闭" }
                    },
                    "ShutdownHook Thread",
                ),
            )
    }
}