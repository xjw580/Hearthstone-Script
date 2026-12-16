package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.io.Closeable
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 浏览器协议连接与认证 HTTP 传输
 * @author 肖嘉威
 * @date 2026/11/8 23:29
 */
internal object AuthTransport {
    val mapper = jacksonObjectMapper()

    /**
     * 共享直连客户端，不自动跟随重定向；认证流程在每次跳转前自行校验目标。
     */
    val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).proxy(object : ProxySelector() {
            override fun select(uri: URI) = listOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: URI?, address: SocketAddress?, error: IOException?) = Unit
        }).build()

    fun fail(code: String): Nothing = throw AuthException(AuthError.fromWireValue(code))

    fun json(url: String): JsonNode {
        val response = http.send(
            HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(10)).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        if (response.statusCode() != 200) fail("BROWSER_CONNECTION_FAILED")
        return mapper.readTree(response.body())
    }

}

/**
 * CDP 与 WebDriver BiDi 的请求响应连接
 * @author 肖嘉威
 * @date 2026/11/8 23:29
 */
internal class AuthBrowserConnection(address: String, endpoint: String) : Closeable, WebSocket.Listener {
    private val pending = ConcurrentHashMap<Long, CompletableFuture<JsonNode>>()
    private val sequence = AtomicLong()
    private val buffer = StringBuilder()
    private val socket: WebSocket

    init {
        val base = URI(endpoint)
        val url = URI(address)
        if (base.scheme != "http" || base.host !in listOf("127.0.0.1", "localhost", "[::1]") ||
            base.port <= 0 || base.userInfo != null || base.rawQuery != null || base.rawFragment != null ||
            base.path !in listOf("", "/") || url.scheme != "ws" || url.host != base.host ||
            url.port != base.port || url.userInfo != null
        ) AuthTransport.fail("INVALID_BROWSER_ENDPOINT")
        socket = AuthTransport.http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
            .buildAsync(url, this).get(10, TimeUnit.SECONDS)
    }

    override fun onOpen(webSocket: WebSocket) {
        webSocket.request(1)
    }

    /**
     * 先组装 WebSocket 文本分片，再按请求 ID 完成等待中的调用；无匹配 ID 的协议事件不作处理。
     */
    override fun onText(
        webSocket: WebSocket,
        data: CharSequence,
        last: Boolean
    ): CompletionStage<*>? {
        buffer.append(data)
        if (buffer.length > 4 * 1024 * 1024) {
            webSocket.abort()
            failPending()
            return null
        }
        if (last) {
            val message = runCatching { AuthTransport.mapper.readTree(buffer.toString()) }.getOrNull()
            buffer.setLength(0)
            message?.let {
                pending.remove(it.path("id").asLong())?.let { waiting ->
                    if (it.has("error") || it.path("type").asText() == "error")
                        waiting.completeExceptionally(
                            IllegalStateException(
                                "Browser protocol error: " + it.path("error").asText()
                            )
                        )
                    else waiting.complete(it.path("result"))
                }
            }
        }
        webSocket.request(1)
        return null
    }

    override fun onClose(
        webSocket: WebSocket,
        statusCode: Int,
        reason: String
    ): CompletionStage<*>? {
        failPending()
        return null
    }

    override fun onError(webSocket: WebSocket, error: Throwable) {
        failPending()
    }

    private fun failPending() {
        pending.values.forEach { it.completeExceptionally(AuthException(AuthErrorCodeEnum.IPC_DISCONNECTED)) }
        pending.clear()
    }

    /**
     * 调用线程等待响应，WebSocket 回调负责完成对应 Future；超时、失败或完成后移除等待项。
     */
    fun call(method: String, params: Map<String, Any?> = emptyMap()): JsonNode {
        val id = sequence.incrementAndGet()
        val future = CompletableFuture<JsonNode>()
        pending[id] = future
        try {
            socket.sendText(
                AuthTransport.mapper.writeValueAsString(
                    BrowserRequest(id, method, params)
                ), true
            )
                .get(10, TimeUnit.SECONDS)
            return future.get(12, TimeUnit.SECONDS)
        } finally {
            pending.remove(id)
        }
    }

    override fun close() {
        failPending(); socket.abort()
    }
}
