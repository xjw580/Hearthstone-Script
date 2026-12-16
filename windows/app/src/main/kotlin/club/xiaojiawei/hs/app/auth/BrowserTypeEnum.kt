package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * 战网登录使用的浏览器类型
 * @author 肖嘉威
 * @date 2026/11/8 22:40
 */
enum class BrowserTypeEnum(
    @get:JsonValue val wireValue: String,
    val displayName: String,
    val executablePath: String,
) {
    CHROME("chrome", "Chrome", "Google/Chrome/Application/chrome.exe"),
    FIREFOX("firefox", "Firefox", "Mozilla Firefox/firefox.exe"),
    EDGE("edge", "Edge", "Microsoft/Edge/Application/msedge.exe");

    companion object {
        /**
         * 按持久化及协议中的固定值解析浏览器，不使用枚举名称或显示名称作为配置值。
         */
        @JvmStatic
        @JsonCreator
        fun fromWireValue(value: String): BrowserTypeEnum =
            entries.firstOrNull { it.wireValue == value } ?: throw AuthException(AuthErrorCodeEnum.INVALID_BROWSER)
    }
}
