package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException

/**
 * 战网认证的已知错误码
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
enum class AuthErrorCodeEnum(val message: String = "操作失败，请重试") {
    ACCOUNT_IDENTITY_UNAVAILABLE("无法读取网页账号信息，请刷新账号概览页后重试"),
    ACCOUNT_ID_INVALID("请先更新账号信息，获取有效账号 ID"),
    ACCOUNT_ID_REQUIRED(ACCOUNT_ID_INVALID.message),
    ACCOUNT_LOGIN_REQUIRED("请在专用浏览器完成登录，保留一个账号概览页后重试"),
    ACCOUNT_MISMATCH("登录账号与配置不一致，请更新该配置的账号信息"),
    ACCOUNT_PAGE_REQUIRED(ACCOUNT_LOGIN_REQUIRED.message),
    ACCOUNT_REGION_UNSUPPORTED("当前仅支持中国战网账号"),
    ATTACH_FAILED("战网连接失败，请重新启动战网"),
    ATTACH_TIMEOUT("操作超时，请重试"),
    AUTH_CONNECT_TIMEOUT("战网认证连接超时"),
    AUTH_FAILED,
    AUTH_REQUEST_TIMEOUT("战网认证请求超时"),
    BATTLE_TAG_UNAVAILABLE(ACCOUNT_IDENTITY_UNAVAILABLE.message),
    BROWSER_GROUP_IN_USE("请先关闭同一配置目录下其他同类型浏览器窗口"),
    BROWSER_NOT_FOUND("未找到该浏览器，请先安装后重试"),
    BROWSER_START_FAILED("浏览器启动失败，请检查程序路径"),
    BROWSER_STOP_FAILED("临时浏览器未能退出，请关闭该配置的浏览器后重试"),
    CLIENT_AGREEMENT_FAILED("战网登录协议确认失败"),
    CLIENT_AGREEMENT_UNAVAILABLE(CLIENT_AGREEMENT_FAILED.message),
    CLIENT_CONTROL_DISABLED("无法操作战网窗口，请检查客户端界面"),
    CLIENT_CONTROL_NOT_FOUND(CLIENT_CONTROL_DISABLED.message),
    CLIENT_IDENTITY_TIMEOUT("战网账号核对超时"),
    CLIENT_IDENTITY_UNAVAILABLE("无法确认战网当前账号，请检查客户端后重试"),
    CLIENT_INVOKE_FAILED(CLIENT_CONTROL_DISABLED.message),
    CLIENT_LOGIN_CANCELLED,
    CLIENT_LOGIN_FAILED,
    CLIENT_LOGIN_IN_PROGRESS("战网正在登录，请等待完成"),
    CLIENT_LOGIN_TIMEOUT("战网登录操作超时，请检查客户端状态"),
    CLIENT_LOGOUT_TIMEOUT(CLIENT_LOGIN_TIMEOUT.message),
    CLIENT_NOT_ATTACHED(ATTACH_FAILED.message),
    CLIENT_NOT_RUNNING("请先启动战网客户端"),
    CLIENT_UI_UNAVAILABLE(CLIENT_CONTROL_DISABLED.message),
    CLIENT_WINDOW_NOT_READY(CLIENT_CONTROL_DISABLED.message),
    INJECTION_DISABLED("请在开发者设置中允许战网注入"),
    INVALID_BROWSER,
    INVALID_BROWSERPATH,
    INVALID_DISPLAY_NAME("配置别名须为 1～100 个字符"),
    INVALID_PLATFORM_PATH("战网程序路径无效"),
    INVALID_PROFILEROOT,
    INVALID_PROFILE_DIRECTORY,
    INVALID_PROFILE_ID,
    INVALID_SERVICE_DESCRIPTOR,
    INVALID_SERVICE_RESPONSE,
    IPC_DISCONNECTED("登录服务已断开，请重新应用配置"),
    IPC_ERROR,
    IPC_MESSAGE_TOO_LARGE,
    LOGIN_REQUIRED("请完成网页登录后重试"),
    METHOD_NOT_FOUND,
    PROFILE_IN_USE("配置正在使用，请关闭对应浏览器窗口"),
    PROFILE_METADATA_INVALID,
    PROFILE_NOT_FOUND,
    PROFILE_NOT_RECOGNIZED,
    RUNTIME_NOT_FOUND("登录服务文件缺失，请检查安装包"),
    SELECTION_CANCELLED,
    SELECTION_TIMEOUT(ATTACH_TIMEOUT.message),
    SERVICE_CLOSED(IPC_DISCONNECTED.message),
    SERVICE_START_FAILED,
    SESSION_IMPORT_FAILED(LOGIN_REQUIRED.message),
    SESSION_REQUIRED("需要更新登录会话"),
    SESSION_EXPIRED("登录会话已过期，请更新登录会话"),
    SESSION_INVALID("登录会话文件损坏，请更新登录会话"),
    SESSION_VERSION_UNSUPPORTED("不支持此登录会话文件版本"),
    SESSION_ACCOUNT_MISMATCH("登录会话与账号配置不一致，请更新登录会话"),
    UNKNOWN,
}

/**
 * 战网认证错误及服务返回的原始错误码
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
data class AuthError(val code: AuthErrorCodeEnum, @get:JsonValue val rawCode: String = code.name) {
    companion object {
        internal fun fromAuthenticationFailure(error: Exception): AuthError = when (error) {
            is AuthException -> error.error
            is HttpConnectTimeoutException -> AuthError(AuthErrorCodeEnum.AUTH_CONNECT_TIMEOUT)
            is HttpTimeoutException -> AuthError(AuthErrorCodeEnum.AUTH_REQUEST_TIMEOUT)
            else -> AuthError(AuthErrorCodeEnum.AUTH_FAILED)
        }

        /**
         * 将已知错误映射为界面可展示的类型；未知错误仍保留原始协议码，便于诊断和返回调用方。
         */
        @JvmStatic
        @JsonCreator
        fun fromWireValue(value: String): AuthError =
            AuthError(AuthErrorCodeEnum.entries.firstOrNull { it.name == value } ?: AuthErrorCodeEnum.UNKNOWN, value)
    }
}

/**
 * 战网认证异常
 * @author 肖嘉威
 * @date 2026/11/8 18:06
 */
class AuthException(val error: AuthError) : Exception(error.rawCode) {
    constructor(code: AuthErrorCodeEnum) : this(AuthError(code))

    val code: AuthErrorCodeEnum
        get() = error.code
}
