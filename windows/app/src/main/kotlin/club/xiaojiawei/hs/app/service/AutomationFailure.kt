package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.auth.AuthErrorCodeEnum
import club.xiaojiawei.hs.app.auth.AuthException
import club.xiaojiawei.hs.app.plugin.IncompleteTemplateException
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException

/**
 * 需要人工修正配置或运行环境的故障
 * @author 肖嘉威
 * @date 2026/11/19 21:26
 */
class AutomationBlockedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * 自动运行故障的取消与恢复判定
 * @author 肖嘉威
 * @date 2026/11/19 21:26
 */
internal object AutomationFailure {
    fun unwrap(failure: Throwable): Throwable {
        var cause = failure
        while ((cause is CompletionException || cause is ExecutionException) && cause.cause != null)
            cause = cause.cause!!
        return cause
    }

    fun isCancellation(failure: Throwable): Boolean = causes(failure).any {
        it is CancellationException || it is InterruptedException
    }

    fun requiresUser(failure: Throwable): Boolean = causes(failure).any {
        it is AutomationBlockedException || it is IncompleteTemplateException || it is LinkageError ||
                it is AuthException && it.code in blockedAuthErrors
    }

    fun requiresPlatformRestart(failure: Throwable): Boolean = when ((failure as? AuthException)?.code) {
        null, AuthErrorCodeEnum.AUTH_CONNECT_TIMEOUT, AuthErrorCodeEnum.AUTH_REQUEST_TIMEOUT -> false
        else -> true
    }

    private fun causes(failure: Throwable): List<Throwable> {
        val result = mutableListOf<Throwable>()
        var cause: Throwable? = failure
        while (cause != null && result.none { it === cause }) {
            result += cause
            cause = cause.cause
        }
        return result
    }

    private val blockedAuthErrors = setOf(
        AuthErrorCodeEnum.ACCOUNT_ID_INVALID, AuthErrorCodeEnum.ACCOUNT_ID_REQUIRED,
        AuthErrorCodeEnum.ACCOUNT_LOGIN_REQUIRED, AuthErrorCodeEnum.ACCOUNT_PAGE_REQUIRED,
        AuthErrorCodeEnum.ACCOUNT_MISMATCH, AuthErrorCodeEnum.ACCOUNT_REGION_UNSUPPORTED,
        AuthErrorCodeEnum.BROWSER_NOT_FOUND, AuthErrorCodeEnum.INJECTION_DISABLED,
        AuthErrorCodeEnum.INVALID_BROWSER, AuthErrorCodeEnum.INVALID_BROWSERPATH,
        AuthErrorCodeEnum.INVALID_DISPLAY_NAME, AuthErrorCodeEnum.INVALID_PLATFORM_PATH,
        AuthErrorCodeEnum.INVALID_PROFILEROOT, AuthErrorCodeEnum.INVALID_PROFILE_DIRECTORY,
        AuthErrorCodeEnum.INVALID_PROFILE_ID, AuthErrorCodeEnum.INVALID_SERVICE_DESCRIPTOR,
        AuthErrorCodeEnum.LOGIN_REQUIRED, AuthErrorCodeEnum.METHOD_NOT_FOUND,
        AuthErrorCodeEnum.PROFILE_METADATA_INVALID, AuthErrorCodeEnum.PROFILE_NOT_FOUND,
        AuthErrorCodeEnum.PROFILE_NOT_RECOGNIZED, AuthErrorCodeEnum.RUNTIME_NOT_FOUND,
        AuthErrorCodeEnum.SESSION_IMPORT_FAILED, AuthErrorCodeEnum.SESSION_REQUIRED,
        AuthErrorCodeEnum.SESSION_EXPIRED, AuthErrorCodeEnum.SESSION_INVALID,
        AuthErrorCodeEnum.SESSION_VERSION_UNSUPPORTED, AuthErrorCodeEnum.SESSION_ACCOUNT_MISMATCH,
    )
}
