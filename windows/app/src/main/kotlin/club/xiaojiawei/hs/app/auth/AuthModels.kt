package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * 认证操作的执行状态
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
enum class OperationStatusEnum {
    @JsonProperty("preparing") PREPARING,
    @JsonProperty("opening") OPENING,
    @JsonProperty("waitingForLogin") WAITING_FOR_LOGIN,
    @JsonProperty("readingSession") READING_SESSION,
    @JsonProperty("closingBrowser") CLOSING_BROWSER,
    @JsonProperty("ready") READY,
    @JsonProperty("failed") FAILED,
    @JsonProperty("cancelled") CANCELLED,
    @JsonProperty("switchingAccount") SWITCHING_ACCOUNT,
    @JsonProperty("loggingInClient") LOGGING_IN_CLIENT,
    @JsonProperty("clientReady") CLIENT_READY,
    @JsonProperty("authenticating") AUTHENTICATING,
    // HTTP 回调提交成功，客户端身份是否就绪仍由 CLIENT_READY 表示。
    @JsonProperty("callbackSubmitted") CALLBACK_SUBMITTED,
}

/**
 * 认证服务事件类型
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
enum class AuthEventKindEnum {
    @JsonProperty("newLogin") NEW_LOGIN,
    @JsonProperty("selection") SELECTION,
    @JsonProperty("clientLogin") CLIENT_LOGIN,
    @JsonProperty("login") LOGIN,
    @JsonProperty("client") CLIENT,
}

/**
 * 战网客户端的账号状态
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
enum class ClientAccountStateEnum {
    @JsonProperty("loggedIn") LOGGED_IN,
    @JsonProperty("login") LOGIN,
    @JsonProperty("notReady") NOT_READY,
    @JsonProperty("unknown") UNKNOWN,
}

/**
 * 客户端配置选择状态
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
enum class ProfileSelectionStatusEnum {
    @JsonProperty("preparing") PREPARING,
    @JsonProperty("ready") READY,
    @JsonProperty("notSelected") NOT_SELECTED,
}

/**
 * 认证操作的查询结果
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class AuthOperation(
    val operationId: String,
    val status: OperationStatusEnum,
    val profile: LoginProfile? = null,
    val error: AuthError? = null,
    val skipped: Boolean = false,
)

/**
 * 认证服务推送事件
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
sealed interface AuthEvent {
    /**
     * 事件不包含作业 ID，用于界面提示；查询某次操作的最终结果须保留 AuthOperation.operationId。
     */
    data class OperationChanged(
        val kind: AuthEventKindEnum,
        val status: OperationStatusEnum,
        val error: AuthError?,
    ) : AuthEvent

    data object ClientAttached : AuthEvent

    data class Disconnected(val error: AuthError = AuthError(AuthErrorCodeEnum.IPC_DISCONNECTED)) : AuthEvent
}

/**
 * 战网客户端当前账号身份
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ClientAccount(
    val state: ClientAccountStateEnum,
    val accountId: String? = null,
    val region: String? = null,
    val battleTag: String? = null,
)

/**
 * 客户端模块绑定结果
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ClientBinding(val attached: Boolean)

/**
 * 客户端当前选择的登录配置
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class SelectedProfile(
    val attached: Boolean,
    val status: ProfileSelectionStatusEnum,
    val profile: LoginProfile? = null,
)

/**
 * 客户端账号登录结果
 * @author 肖嘉威
 * @date 2026/11/8 22:46
 */
data class ClientLoginResult(val skipped: Boolean)
