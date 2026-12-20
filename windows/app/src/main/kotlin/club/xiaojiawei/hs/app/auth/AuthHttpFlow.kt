package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.readValue
import java.net.HttpCookie
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.swing.text.MutableAttributeSet
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLEditorKit
import javax.swing.text.html.parser.ParserDelegator

/**
 * 战网网页登录事务与客户端回调
 * @author 肖嘉威
 * @date 2026/11/8 23:35
 */
internal class AuthHttpFlow(
    private val session: AuthSession,
    private val exchange: (URI, ByteArray?, Map<String, String>) -> Response = ::send,
) {
    data class Response(val status: Int, val headers: Map<String, List<String>>, val body: ByteArray) {
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
    }

    private val cookies = session.cookies.toMutableList()
    private val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)

    init {
        if (cookies.any {
                it.domain.removePrefix(".") !in setOf(
                    "163.com", "oauth.g.mkey.163.com",
                    "battlenet.com.cn", "account.battlenet.com.cn", "oauth.battlenet.com.cn"
                )
            })
            AuthTransport.fail("COOKIE_DOMAIN_REJECTED")
    }

    /**
     * 发送前校验外部地址或本机回调地址；仅向外部认证站点附带匹配的 Cookie。
     * 响应中的 Cookie 更新本次事务副本，本机回调不携带浏览器 Cookie。
     */
    private fun request(
        url: URI,
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
        callback: Boolean = false
    ): Response {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        if (System.nanoTime() > deadline) AuthTransport.fail("AUTH_TIMEOUT")
        if (callback) localCallback(url) else external(url)
        val all = linkedMapOf("User-Agent" to session.userAgent, "Accept" to "*/*")
        all.putAll(headers)
        if (!callback) {
            val matched =
                cookies.filter { AuthBrowserSession.cookieMatches(it, url) }.sortedByDescending { it.path.length }
            if (matched.isNotEmpty()) all["Cookie"] = matched.joinToString("; ") { it.name + "=" + it.value }
        }
        val response = exchange(url, body, all)
        if (response.body.size > 2 * 1024 * 1024) AuthTransport.fail("RESPONSE_TOO_LARGE")
        if (!callback) {
            response.headers.filterKeys { it.equals("Set-Cookie", true) }.values.flatten().forEach { header ->
                runCatching { HttpCookie.parse(header) }.getOrDefault(emptyList()).forEach { value ->
                    val domain = value.domain?.lowercase()?.let { "." + it.removePrefix(".") } ?: url.host
                    val normalized = domain.removePrefix(".")
                    if (url.host != normalized && !url.host.endsWith("." + normalized)) return@forEach
                    val defaultPath = url.path.substringBeforeLast('/', "").ifEmpty { "/" }
                    val path = value.path?.takeIf { it.startsWith("/") } ?: defaultPath
                    cookies.removeIf { it.name == value.name && it.domain.removePrefix(".") == normalized && it.path == path }
                    if (value.maxAge != 0L) cookies.add(
                        AuthCookie(
                            value.name, value.value, domain, path, value.secure,
                            if (value.maxAge < 0) -1 else System.currentTimeMillis() / 1000 + value.maxAge
                        )
                    )
                }
            }
        }
        return response
    }

    private fun follow(initial: URI, initialResponse: Response? = null): Pair<URI, ByteArray> {
        var current = initial
        var currentResponse = initialResponse
        repeat(12) {
            val response = currentResponse ?: request(current)
            if (response.status in listOf(301, 302, 303, 307, 308)) {
                current = current.resolve(response.header("Location") ?: AuthTransport.fail("MISSING_REDIRECT"))
                external(current)
                currentResponse = null
            } else {
                if (response.status != 200) AuthTransport.fail("PAGE_HTTP_STATUS_" + response.status)
                return current to response.body
            }
        }
        AuthTransport.fail("TOO_MANY_REDIRECTS")
    }

    private inline fun <reified T> api(url: URI, payload: OAuthLoginRequest?, referer: String): T? {
        val headers = linkedMapOf(
            "X-Device-Id" to session.deviceId, "Accept" to "application/json, text/plain, */*",
            "Origin" to AuthBrowserSession.ORIGIN, "Referer" to referer
        )
        if (payload != null) headers["Content-Type"] = "application/json"
        val response = request(url, payload?.let { AuthTransport.mapper.writeValueAsBytes(it) }, headers)
        if (response.status == 401) AuthTransport.fail("SESSION_EXPIRED")
        if (response.status != 200) AuthTransport.fail(
            "API_" + url.path.substringAfterLast('/').uppercase() + "_HTTP_STATUS_" + response.status
        )
        val result = AuthProtocol.mapper.readValue<OAuthResponse<T>>(response.body)
        if (result?.code != 0) AuthTransport.fail("LOGIN_REQUIRED")
        return result.data
    }

    /**
     * 沿战网入口、网易 OAuth、战网完成页执行认证，再将完成页数据提交给原入口指定的本机回调。
     * 校验 OAuth 客户端、state 和回调地址的关联；回调成功只代表已提交认证，不代表客户端已完成登录。
     */
    fun run(initial: String): AuthSession {
        val entry = entry(initial)
        val callback = parameters(entry).getValue("return")
        val front = follow(entry).first
        val redirect = authorize(front)
        val (end, html) = follow(redirect)
        if (end.path != "/login/flow/end") AuthTransport.fail("NOT_CLIENT_COMPLETION_PAGE")
        val (destination, data) = completion(html.toString(Charsets.UTF_8))
        if (destination != callback || data.isEmpty()) AuthTransport.fail("CALLBACK_BINDING_MISMATCH")
        val response = request(
            URI(destination), data.toByteArray(Charsets.UTF_8),
            mapOf(
                "Content-Type" to "text/plain",
                "Origin" to AuthBrowserSession.ACCOUNT,
                "Referer" to AuthBrowserSession.ACCOUNT + "/"
            ), true
        )
        if (response.status !in 200..299) AuthTransport.fail("CLIENT_CALLBACK_HTTP_STATUS_" + response.status)
        return updatedSession()
    }

    /**
     * 使用已保存的账号会话换取炉石桌面端一次性登录令牌。
     */
    fun exchangeGameLoginToken(): ByteArray {
        val callbackRoot = URI("blizzard-hearthstone://localhost:0/")
        val flow = AuthBrowserSession.ACCOUNT + "/login/zh/flow/wtcg-and.app" +
                "?externalChallenge=login" +
                "&continuation-type=NATIVE_HANDOFF" +
                "&client-environment=web-view" +
                "&app=wtcg-and" +
                "&ref=" + encode(callbackRoot.toString())
        val entry = URI(AuthBrowserSession.ACCOUNT + "/login/logout?ref=" + encode(flow))
        var page = follow(entry)
        if (page.first.host == "account.battlenet.com.cn" && page.first.path == "/login/zh/") {
            page = submitNeteaseLogin(page)
        }
        val callback = followGameCallback(authorize(page.first), callbackRoot)
        val token = parameters(callback).entries.firstOrNull { (name, _) ->
            name.equals("ST", true) || name.equals("token", true) ||
                    name.equals("web_token", true) || name.equals("code", true)
        }?.value ?: AuthTransport.fail("GAME_LOGIN_TOKEN_MISSING")
        if (token.length !in 16..512 || token.any { it.code !in 0x21..0x7e }) {
            AuthTransport.fail("GAME_LOGIN_TOKEN_INVALID")
        }
        return token.toByteArray(Charsets.US_ASCII)
    }

    private fun authorize(front: URI): URI {
        if (front.host != "oauth.g.mkey.163.com" || front.path != "/oauth-front/") AuthTransport.fail("UNEXPECTED_AUTHENTICATION_PAGE")
        val fields = parameters(front)
        if (fields["client_id"] != "ld12" || fields["redirect_uri"] != AuthBrowserSession.ACCOUNT + "/login/signin/ntes" ||
            fields["state"].isNullOrEmpty()
        ) AuthTransport.fail("UNEXPECTED_OAUTH_CLIENT")
        val clientId = fields.getValue("client_id")
        val redirectUri = fields.getValue("redirect_uri")
        val state = fields.getValue("state")
        val query = "client_id=${encode(clientId)}&redirect_uri=${encode(redirectUri)}&state=${encode(state)}"
        api<JsonNode>(URI(AuthBrowserSession.ORIGIN + "/oauth/config?" + query), null, front.toString())
        val login = api<OAuthLoginResult>(
            URI(AuthBrowserSession.ORIGIN + "/oauth/login"),
            OAuthLoginRequest(clientId, redirectUri, state, session.aid), front.toString()
        )
        val redirect = runCatching {
            URI(
                login?.redirectUri ?: AuthTransport.fail("INVALID_AUTHORIZATION_REDIRECT")
            )
        }.getOrElse { AuthTransport.fail("INVALID_AUTHORIZATION_REDIRECT") }
        external(redirect)
        val redirected = parameters(redirect)
        if (redirect.host != "account.battlenet.com.cn" || redirect.path != "/login/signin/ntes" ||
            redirected["state"] != fields["state"] || redirected["code"].isNullOrEmpty()
        ) AuthTransport.fail("UNEXPECTED_AUTHORIZATION_REDIRECT")
        return redirect
    }

    private fun submitNeteaseLogin(page: Pair<URI, ByteArray>): Pair<URI, ByteArray> {
        val (action, fields) = neteaseForm(page.first, page.second.toString(Charsets.UTF_8))
        val csrfResponse = request(
            page.first.resolve("/login/csrf-token"), byteArrayOf(),
            mapOf(
                "Origin" to AuthBrowserSession.ACCOUNT,
                "Referer" to page.first.toString(),
                "X-Requested-With" to "XMLHttpRequest",
            )
        )
        if (csrfResponse.status != 200) AuthTransport.fail("CSRF_HTTP_STATUS_" + csrfResponse.status)
        val csrfToken = csrfResponse.body.toString(Charsets.UTF_8).trim()
        if (csrfToken.isEmpty() || csrfToken.length > 512 || '\r' in csrfToken || '\n' in csrfToken) {
            AuthTransport.fail("INVALID_CSRF_TOKEN")
        }
        fields["csrftoken"] = csrfToken
        val body = fields.entries.joinToString("&") { (name, value) -> "${encode(name)}=${encode(value)}" }
            .toByteArray(Charsets.UTF_8)
        val response = request(
            action, body,
            mapOf(
                "Content-Type" to "application/x-www-form-urlencoded",
                "Origin" to AuthBrowserSession.ACCOUNT,
                "Referer" to page.first.toString(),
            )
        )
        return follow(action, response)
    }

    private fun neteaseForm(page: URI, html: String): Pair<URI, LinkedHashMap<String, String>> {
        var inTargetForm = false
        var found = false
        var action: URI? = null
        val fields = linkedMapOf<String, String>()
        val parser = object : HTMLEditorKit.ParserCallback() {
            override fun handleStartTag(tag: HTML.Tag, attributes: MutableAttributeSet, position: Int) {
                if (tag == HTML.Tag.FORM && attributes.getAttribute(HTML.Attribute.ID)?.toString() == "ntesLogin") {
                    if (found || !attributes.getAttribute(HTML.Attribute.METHOD).toString().equals("post", true)) {
                        AuthTransport.fail("INVALID_NETEASE_LOGIN_FORM")
                    }
                    val rawAction = attributes.getAttribute(HTML.Attribute.ACTION)?.toString()
                        ?: AuthTransport.fail("INVALID_NETEASE_LOGIN_FORM")
                    action = page.resolve(rawAction).also {
                        external(it)
                        if (it.host != "account.battlenet.com.cn" || it.path != "/login/signin/ntes") {
                            AuthTransport.fail("INVALID_NETEASE_LOGIN_FORM")
                        }
                    }
                    found = true
                    inTargetForm = true
                }
            }

            override fun handleSimpleTag(tag: HTML.Tag, attributes: MutableAttributeSet, position: Int) {
                if (tag != HTML.Tag.INPUT || !inTargetForm ||
                    !attributes.getAttribute(HTML.Attribute.TYPE).toString().equals("hidden", true)
                ) return
                val name = attributes.getAttribute(HTML.Attribute.NAME)?.toString()
                    ?: AuthTransport.fail("INVALID_NETEASE_LOGIN_FORM")
                val value = attributes.getAttribute(HTML.Attribute.VALUE)?.toString()
                    ?: AuthTransport.fail("INVALID_NETEASE_LOGIN_FORM")
                if (name.isEmpty() || fields.put(name, value) != null) AuthTransport.fail("INVALID_NETEASE_LOGIN_FORM")
            }

            override fun handleEndTag(tag: HTML.Tag, position: Int) {
                if (tag == HTML.Tag.FORM && inTargetForm) inTargetForm = false
            }
        }
        ParserDelegator().parse(html.reader(), parser, true)
        if (!found || fields["fromApp"].isNullOrEmpty() || fields["scene"] != "1" ||
            fields["flowTrackingId"].isNullOrEmpty() || fields["csrftoken"].isNullOrEmpty()
        ) AuthTransport.fail("NETEASE_LOGIN_FORM_MISSING")
        return requireNotNull(action) to fields
    }

    private fun followGameCallback(initial: URI, callbackRoot: URI): URI {
        var current = initial
        repeat(12) {
            val response = request(current)
            if (response.status !in listOf(301, 302, 303, 307, 308)) {
                AuthTransport.fail("CALLBACK_REDIRECT_HTTP_STATUS_" + response.status)
            }
            val next = current.resolve(response.header("Location") ?: AuthTransport.fail("MISSING_REDIRECT"))
            if (next.scheme.equals(callbackRoot.scheme, true) && next.host.equals(callbackRoot.host, true) &&
                next.port == callbackRoot.port && next.userInfo == null
            ) return next
            external(next)
            current = next
        }
        AuthTransport.fail("TOO_MANY_REDIRECTS")
    }

    private fun updatedSession(): AuthSession {
        return AuthSession(session.aid, session.deviceId, session.userAgent, cookies).also {
            it.account = session.account
        }
    }

    companion object {
        private fun encode(text: String) = URLEncoder.encode(text, Charsets.UTF_8)

        /**
         * 解析 URL 编码参数并拒绝重复键，避免同一认证参数出现多个不同解释。
         */
        fun parameters(uri: URI): Map<String, String> {
            val result = linkedMapOf<String, String>()
            for (item in uri.rawQuery.orEmpty().split('&').filter { it.isNotBlank() }) {
                val key = URLDecoder.decode(item.substringBefore('='), Charsets.UTF_8)
                val value = URLDecoder.decode(item.substringAfter('=', ""), Charsets.UTF_8)
                if (result.put(key, value) != null) AuthTransport.fail("INVALID_OAUTH_PARAMETERS")
            }
            return result
        }

        fun external(uri: URI) {
            if (uri.scheme != "https" || uri.host !in setOf(
                    "account.battlenet.com.cn",
                    "oauth.g.mkey.163.com",
                    "oauth.battlenet.com.cn"
                ) ||
                uri.port !in listOf(-1, 443) || uri.userInfo != null
            ) AuthTransport.fail("EXTERNAL_DESTINATION_REJECTED")
        }

        fun localCallback(uri: URI) {
            if (uri.scheme != "http" || uri.host != "127.0.0.1" || uri.port !in 1..65535 || uri.userInfo != null ||
                !uri.path.matches(Regex("/login-callback/[0-9]+")) || uri.rawQuery != null || uri.rawFragment != null
            )
                AuthTransport.fail("CALLBACK_DESTINATION_REJECTED")
        }

        fun entry(raw: String): URI {
            val uri = runCatching { URI(raw) }.getOrElse { AuthTransport.fail("INVALID_LOGIN_URL") }
            external(uri)
            if (uri.host != "account.battlenet.com.cn" || uri.path != "/login/flow/start") AuthTransport.fail("INVALID_LOGIN_URL")
            val fields = parameters(uri)
            if (fields["state"].isNullOrEmpty() || fields["return"].isNullOrEmpty()) AuthTransport.fail("INVALID_LOGIN_URL")
            localCallback(URI(fields.getValue("return")))
            return uri
        }

        /**
         * 只提取唯一 hostedFlowCallback 元素的数据，不执行完成页脚本。
         */
        fun completion(html: String): Pair<String, String> {
            val matches = mutableListOf<Pair<String, String>>()
            val parser = object : HTMLEditorKit.ParserCallback() {
                private fun inspect(attributes: MutableAttributeSet) {
                    if (attributes.getAttribute(HTML.Attribute.ID)?.toString() == "hostedFlowCallback") {
                        matches.add(
                            (attributes.getAttribute("data-callback-url")?.toString() ?: "") to
                                    (attributes.getAttribute("data-callback-data")?.toString() ?: "")
                        )
                    }
                }

                override fun handleStartTag(tag: HTML.Tag, attributes: MutableAttributeSet, position: Int) =
                    inspect(attributes)

                override fun handleSimpleTag(tag: HTML.Tag, attributes: MutableAttributeSet, position: Int) =
                    inspect(attributes)
            }
            ParserDelegator().parse(html.reader(), parser, true)
            return matches.singleOrNull() ?: AuthTransport.fail("CALLBACK_ELEMENT_MISSING_OR_AMBIGUOUS")
        }

        /**
         * 响应头与响应体分别受超时限制；限量读取流，交由 request 判断是否超出响应大小上限。
         */
        private fun send(uri: URI, body: ByteArray?, headers: Map<String, String>): Response {
            val builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12))
            headers.forEach { (name, value) -> builder.header(name, value) }
            if (body == null) builder.GET() else builder.POST(HttpRequest.BodyPublishers.ofByteArray(body))
            val response = AuthTransport.http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { input ->
                val content = CompletableFuture<ByteArray>()
                val reader = Thread.ofVirtual().start {
                    try {
                        content.complete(input.readNBytes(2 * 1024 * 1024 + 1))
                    } catch (error: Throwable) {
                        content.completeExceptionally(error)
                    }
                }
                try {
                    return Response(response.statusCode(), response.headers().map(), content.get(12, TimeUnit.SECONDS))
                } finally {
                    reader.interrupt()
                }
            }
        }
    }
}
