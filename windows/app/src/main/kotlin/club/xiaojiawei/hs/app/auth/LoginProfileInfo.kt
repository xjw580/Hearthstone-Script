package club.xiaojiawei.hs.app.auth

import java.time.Instant

/**
 * 本地登录配置的身份与有效性信息
 * @author 肖嘉威
 * @date 2026/11/8 22:43
 */
data class LoginProfileInfo(
    val profile: LoginProfile,
    val displayName: String,
    val createdAt: String? = null,
    val battleTag: String? = null,
    val accountId: String? = null,
    val region: String? = null,
    val invalidReason: AuthErrorCodeEnum? = null,
    val sessionExpiresAt: Instant? = null,
) {
    /**
     * 表示配置身份元数据通过校验且存在独立会话，不保证服务端仍接受凭证。
     */
    val valid: Boolean
        get() = invalidReason == null
}
