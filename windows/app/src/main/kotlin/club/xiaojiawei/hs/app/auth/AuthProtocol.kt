package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/**
 * 认证固定协议的数据读写
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
internal object AuthProtocol {
    const val VERSION = 1

    val mapper = jacksonObjectMapper().apply {
        enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        coercionConfigFor(LogicalType.Textual)
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
        for (type in listOf(LogicalType.Integer, LogicalType.Boolean)) {
            coercionConfigFor(type)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
        }
        coercionConfigFor(LogicalType.Boolean)
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
    }
}

/**
 * 浏览器协议请求
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
internal data class BrowserRequest(val id: Long, val method: String, val params: Map<String, Any?>)

/**
 * 注入模块请求的协议外层
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class NativeRequest<T>(
    val version: Int,
    val id: String,
    val token: String,
    val method: String,
    val params: T?,
)

/**
 * 注入模块请求引用的进程绑定
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class NativeBindingReference(val battleNetPid: Int? = null, val bindingId: String? = null)

/**
 * 注入模块初始化报告
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class NativeInitializationParams(
    val success: Boolean? = null,
    val stage: String? = null,
    val code: Int? = null,
)

/**
 * 注入模块提交的登录地址
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class NativeLoginParams(val loginUrl: String? = null)

/**
 * 注入模块请求的处理结果
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class NativeAccepted(val accepted: Boolean = true, val operationId: String? = null)

/**
 * 注入模块请求的错误码
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
internal data class NativeError(val code: String)

/**
 * 注入模块请求的响应
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class NativeResponse(
    val id: String,
    val ok: Boolean,
    val result: NativeAccepted? = null,
    val error: NativeError? = null,
    val version: Int = AuthProtocol.VERSION,
)

/**
 * 网易快捷登录请求
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
internal data class OAuthLoginRequest(
    @get:JsonProperty("client_id") val clientId: String,
    @get:JsonProperty("redirect_uri") val redirectUri: String,
    val state: String,
    val aid: Any,
    @get:JsonProperty("from_recover") val fromRecover: Boolean = false,
)

/**
 * 网易认证接口响应
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class OAuthResponse<T>(val code: Int? = null, val data: T? = null)

/**
 * 网易快捷登录返回的跳转地址
 * @author 肖嘉威
 * @date 2026/11/9 12:25
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class OAuthLoginResult(@param:JsonProperty("redirect_uri") val redirectUri: String? = null)
