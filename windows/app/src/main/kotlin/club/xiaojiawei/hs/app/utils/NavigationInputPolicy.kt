package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.enums.ModeEnum

/**
 * 页面导航与离线重连的输入许可校验。
 */
object NavigationInputPolicy {
    enum class TargetEnum { GAME_LOBBY, PLATFORM_LAUNCHER, GAME_RECONNECT }

    fun allows(
        target: TargetEnum,
        currentMode: ModeEnum?,
        nextMode: ModeEnum?,
        working: Boolean,
        mouseEnabled: Boolean,
        currentWindow: Boolean,
        manualTest: Boolean = false,
    ): Boolean {
        if (manualTest) return true
        if (!working || !mouseEnabled || !currentWindow) return false
        if (target == TargetEnum.GAME_RECONNECT) return true
        if (nextMode != null || currentMode == ModeEnum.GAMEPLAY) return false
        return target == TargetEnum.PLATFORM_LAUNCHER || currentMode != null
    }
}
