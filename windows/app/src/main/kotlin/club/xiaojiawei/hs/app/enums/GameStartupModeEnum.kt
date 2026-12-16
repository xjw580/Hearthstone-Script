package club.xiaojiawei.hs.app.enums

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_CN_NAME
import club.xiaojiawei.hs.app.interfaces.Comment
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.MouseUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.UiAutomation
import club.xiaojiawei.hs.app.utils.UiAutomationException
import club.xiaojiawei.hs.app.utils.UiControlTypeEnum
import club.xiaojiawei.hs.app.utils.UiIntPropertyEnum
import club.xiaojiawei.hs.app.utils.UiStringPropertyEnum
import com.sun.jna.platform.win32.WinDef
import java.awt.Point
import java.io.IOException

/**
 * @author 肖嘉威
 * @date 2025/10/7 15:48
 */
enum class GameStartupModeEnum(val label: String, override val comment: String, val exec: () -> Unit) : Comment {

//    GAME_ARG(
//        GAME_CN_NAME,
//        "通过向${GAME_CN_NAME}传递参数的方式启动",
//        {
//            Path(ConfigEnum.GAME_PATH.getString(), GAME_PROGRAM_NAME).let {
//                it.exists().ifTrue {
//                    CMDUtil.directExec(it.toString(), "-launch", "-uid", "hs_beta")
//                }
//            }
//        }),

    UI_AUTOMATION_INVOKE(
        "UIAutomation",
        "通过UI Automation调用${PLATFORM_CN_NAME}窗口里的进入游戏按钮的方式启动，无法最小化完成",
        launch@{
            val window = GameUtil.findPlatformHWND() ?: return@launch
            try {
                UiAutomation().use { automation ->
                    automation.call {
                        root(window).use { root ->
                            root.findRaw(500) {
                                number(UiIntPropertyEnum.CONTROL_TYPE) == UiControlTypeEnum.BUTTON.id &&
                                        text(UiStringPropertyEnum.NAME).startsWith("进入游戏: ${GAME_CN_NAME},")
                            }?.use { button ->
                                if (button.number(UiIntPropertyEnum.IS_ENABLED) != 0) button.invoke()
                            }
                        }
                    }
                }
            } catch (error: UiAutomationException) {
                log.warn(error) { "UIaInvoke启动${GAME_CN_NAME}失败" }
            } catch (error: IOException) {
                log.warn(error) { "UI Automation动态库加载失败" }
            }
        }),

    MESSAGE_INVOKE(
        "Message",
        "通过模拟鼠标消息点击${PLATFORM_CN_NAME}窗口里的进入游戏按钮的方式启动，可以最小化完成",
        {
            val platformHWND = GameUtil.findPlatformHWND()
            val rect = WinDef.RECT()
            SystemUtil.updateRECT(platformHWND, rect)
            MouseUtil.leftPlatformButtonClick(
                Point(145, rect.bottom - rect.top - 150),
                platformHWND,
                MouseControlModeEnum.MESSAGE.code,
            )
            SystemUtil.delayShort()
            MouseUtil.leftPlatformButtonClick(
                Point(145, rect.bottom - rect.top - 130),
                platformHWND,
                MouseControlModeEnum.MESSAGE.code,
            )
        }),
    ;

    override fun toString(): String = label
}
