package club.xiaojiawei.hs.app.auth

import java.io.Closeable
import java.net.URI
import java.time.Duration

/**
 * 注入模块的登录通信接口
 * @author 肖嘉威
 * @date 2026/11/9 10:32
 */
internal interface AuthIpc : Closeable {
    fun bind(process: ClientProcess, onLogin: (LoginRequest) -> LoginAccepted): AuthIpcBinding
}

/**
 * 单个战网进程的通信绑定
 * @author 肖嘉威
 * @date 2026/11/9 10:32
 */
internal interface AuthIpcBinding : Closeable {
    fun awaitInitialized(timeout: Duration): NativeInitialization
    fun setManaged(enabled: Boolean)
}

internal data class ClientProcess(val pid: Int, val identity: String)
internal data class LoginRequest(val process: ClientProcess, val url: URI)
internal data class LoginAccepted(val operationId: String)

/**
 * 注入模块初始化结果
 * @author 肖嘉威
 * @date 2026/11/9 10:32
 */
internal sealed interface NativeInitialization {
    data object Ready : NativeInitialization
    data class Failed(val stage: String, val code: Int) : NativeInitialization
    data object TimedOut : NativeInitialization
}
