package club.xiaojiawei.hs.app.consts

import java.awt.Toolkit
import java.time.ZoneOffset

/**
 * 存储脚本常量
 * @author 肖嘉威
 * @date 2023/7/3 21:12
 */

val SCREEN_SCALE = Toolkit.getDefaultToolkit().screenResolution / 96.0

const val GAME_CN_NAME: String = "炉石传说"
const val PLATFORM_CN_NAME: String = "战网"
const val PLATFORM_LOGIN_CN_NAME: String = "战网登录"
const val GAME_US_NAME: String = "Hearthstone"
const val PLATFORM_US_NAME: String = "Battle.net"

/**
 * 本脚本的程序名
 */
const val PROGRAM_NAME: String = "hs-script"

/**
 * 项目名
 */
const val PROJECT_NAME: String = "Hearthstone-Script"

/**
 * 炉石传说程序名
 */
const val GAME_PROGRAM_NAME: String = "$GAME_US_NAME.exe"

/**
 * 战网程序名
 */
const val PLATFORM_PROGRAM_NAME: String = "$PLATFORM_US_NAME.exe"

/**
 * 作者
 */
const val AUTHOR: String = "XiaoJiawei"

val ZONE_OFFSET by lazy { ZoneOffset.ofHours(8) }

/*软件参数*/
const val ARG_PAUSE: String = "--pause="
const val ARG_PID: String = "--pid="
const val ARG_PAGE: String = "--page="
const val ARG_AOT: String = "--aot"
const val ARG_UPDATE: String = "--update"