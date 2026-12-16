package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.databind.JsonNode
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 浏览器快捷登录会话与网页账号身份采集
 * @author 肖嘉威
 * @date 2026/11/8 23:32
 */
internal object AuthBrowserSession {
    const val ORIGIN = "https://oauth.g.mkey.163.com"
    const val ACCOUNT = "https://account.battlenet.com.cn"
    private val mapper get() = AuthTransport.mapper
    private const val SNAPSHOT =
        "{account:localStorage.getItem('BX_CURRENT_ACCOUNT'),device:localStorage.getItem('LOGIN_DEVKIT_ID'),userAgent:navigator.userAgent}"
    private val accountExpression = """(async()=>{
        if(location.origin!=='https://account.battlenet.com.cn')return null;
        const options={credentials:'same-origin',redirect:'error'};
        const a=await fetch('/api/',options).then(r=>r.ok?r.json():null);
        if(!a?.authenticated)return {authenticated:false};
        const d=await fetch('/api/details',options).then(r=>r.ok?r.json():null);
        const check=await fetch('/api/',options).then(r=>r.ok?r.json():null);
        if(!check?.authenticated||check.accountId!==a.accountId)return {authenticated:false};
        return {authenticated:true,accountId:String(a.accountId),safeId:Number.isSafeInteger(a.accountId),battleTag:d?.battleTag,region:window.AccountSettingsProperties?.region};
    })()"""

    /**
     * 按主机或域、路径边界、HTTPS 标志和过期时间筛选 Cookie；前导点表示允许子域匹配。
     */
    fun cookieMatches(cookie: AuthCookie, uri: URI, now: Long = System.currentTimeMillis() / 1000): Boolean {
        val domain = cookie.domain.removePrefix(".")
        val domainMatch = uri.host == domain || cookie.domain.startsWith(".") && uri.host.endsWith("." + domain)
        val path = cookie.path.ifEmpty { "/" }
        val pathMatch =
            uri.path == path || uri.path.startsWith(path) && (path.endsWith("/") || uri.path.getOrNull(path.length) == '/')
        return domainMatch && pathMatch && (!cookie.secure || uri.scheme == "https") && (cookie.expires <= 0 || cookie.expires > now)
    }

    /**
     * 将网页存储和 Cookie 转成可用于网易快捷登录的会话，保留 aid 原有的字符串或数字类型。
     * 这里只确认快捷登录凭证，战网账号身份由 account 单独读取。
     */
    fun normalize(snapshot: JsonNode, cookies: List<AuthCookie>, type: BrowserTypeEnum): AuthSession {
        val account = runCatching { mapper.readTree(snapshot.path("account").asText()) }.getOrNull()
        val device = runCatching { mapper.readTree(snapshot.path("device").asText()) }.getOrNull()
        val aidNode = account?.get("aid")?.takeIf { (it.isTextual || it.isIntegralNumber) && it.asText().isNotBlank() }
            ?: AuthTransport.fail("LOGIN_REQUIRED")
        val aid = mapper.convertValue(aidNode, Any::class.java)
        if (account.path("login_success").asBoolean().not() || device?.isTextual != true ||
            device.asText().isBlank() || device.asText().any { it == '\r' || it == '\n' }
        ) AuthTransport.fail("LOGIN_REQUIRED")
        val ua = snapshot.path("userAgent").asText()
        if (ua.isBlank() || ua.any { it == '\r' || it == '\n' }) AuthTransport.fail("SESSION_IMPORT_FAILED")
        if (type == BrowserTypeEnum.FIREFOX && !ua.contains("Firefox/") || type == BrowserTypeEnum.EDGE && !ua.contains(
                "Edg/"
            )
        )
            AuthTransport.fail("BROWSER_MISMATCH")
        val selected = cookies.filter { cookieMatches(it, URI(ORIGIN + "/oauth/login")) }
        if (selected.none {
                it.name in listOf(
                    "OAUTH_SDK_USER_TOKEN",
                    "OAUTH_SDK_DEV_ACCOUNTS"
                )
            }) AuthTransport.fail("LOGIN_REQUIRED")
        return AuthSession(aid, device.asText(), ua, selected.toMutableList())
    }

    private fun cookie(node: JsonNode, bidi: Boolean): AuthCookie {
        val value = if (!bidi) node.path("value").asText() else when (node.path("value").path("type").asText()) {
            "string" -> node.path("value").path("value").asText()
            "base64" -> Base64.getDecoder().decode(node.path("value").path("value").asText()).toString(Charsets.UTF_8)
            else -> AuthTransport.fail("SESSION_IMPORT_FAILED")
        }
        return AuthCookie(
            node.path("name").asText(), value, node.path("domain").asText(), node.path("path").asText("/"),
            node.path("secure").asBoolean(), node.path(if (bidi) "expiry" else "expires").asLong(-1)
        )
    }

    /**
     * 通过 Firefox BiDi 或 Chromium CDP 打开同源后台页，读取存储与 Cookie。
     * 结束时释放本次创建的标签页和协议会话，不在此处关闭浏览器进程。
     */
    fun import(browser: AuthBrowserRuntime.Browser): AuthSession {
        val endpoint = browser.endpoint
        if (browser.type == BrowserTypeEnum.FIREFOX) {
            AuthBrowserConnection(endpoint.replace("http:", "ws:") + "/session", endpoint).use { connection ->
                var context: String? = null
                var owned = false
                try {
                    val session = connection.call(
                        "session.new",
                        mapOf("capabilities" to mapOf("alwaysMatch" to mapOf("browserName" to "firefox")))
                    )
                    owned = true
                    if (session.path("capabilities").path("browserName")
                            .asText() != "firefox"
                    ) AuthTransport.fail("BROWSER_MISMATCH")
                    context = connection.call("browsingContext.create", mapOf("type" to "tab", "background" to true))
                        .path("context").asText()
                    connection.call(
                        "browsingContext.navigate",
                        mapOf("context" to context, "url" to ORIGIN + "/robots.txt", "wait" to "complete")
                    )
                    val result = connection.call(
                        "script.evaluate", mapOf(
                            "expression" to
                                    ("location.origin === " + mapper.writeValueAsString(ORIGIN) + " ? JSON.stringify(" + SNAPSHOT + ") : null"),
                            "target" to mapOf("context" to context), "awaitPromise" to false
                        )
                    )
                    if (result.path("type").asText() != "success" || result.path("result").path("type")
                            .asText() != "string"
                    )
                        AuthTransport.fail("SESSION_IMPORT_FAILED")
                    val cookies = linkedMapOf<List<String>, AuthCookie>()
                    for (domain in listOf("oauth.g.mkey.163.com", ".oauth.g.mkey.163.com", "163.com", ".163.com")) {
                        connection.call(
                            "storage.getCookies", mapOf(
                                "filter" to mapOf("domain" to domain),
                                "partition" to mapOf("type" to "context", "context" to context)
                            )
                        ).path("cookies").forEach {
                            val c = cookie(it, true)
                            cookies[listOf(c.name, c.domain, c.path)] = c
                        }
                    }
                    return normalize(
                        mapper.readTree(result.path("result").path("value").asText()),
                        cookies.values.toList(),
                        browser.type
                    )
                } finally {
                    context?.let { runCatching { connection.call("browsingContext.close", mapOf("context" to it)) } }
                    if (owned) runCatching { connection.call("session.end") }
                }
            }
        }
        val version = AuthTransport.json(endpoint + "/json/version")
        AuthBrowserConnection(version.path("webSocketDebuggerUrl").asText(), endpoint).use { connection ->
            var target: String? = null
            try {
                target =
                    connection.call("Target.createTarget", mapOf("url" to ORIGIN + "/robots.txt", "background" to true))
                        .path("targetId").asText()
                val tab = AuthTransport.json(endpoint + "/json/list").firstOrNull { it.path("id").asText() == target }
                    ?: AuthTransport.fail("SESSION_IMPORT_FAILED")
                AuthBrowserConnection(tab.path("webSocketDebuggerUrl").asText(), endpoint).use { page ->
                    var snapshot: JsonNode? = null
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    while (System.nanoTime() < deadline) {
                        val value = page.call(
                            "Runtime.evaluate", mapOf(
                                "expression" to
                                        ("location.origin === " + mapper.writeValueAsString(ORIGIN) + " ? " + SNAPSHOT + " : null"),
                                "returnByValue" to true
                            )
                        ).path("result").path("value")
                        if (value.isObject) {
                            snapshot = value; break
                        }
                        Thread.sleep(100)
                    }
                    val cookies = page.call("Network.getCookies", mapOf("urls" to listOf(ORIGIN + "/oauth/login")))
                        .path("cookies").map { cookie(it, false) }
                    return normalize(snapshot ?: AuthTransport.fail("SESSION_IMPORT_FAILED"), cookies, browser.type)
                }
            } finally {
                target?.let { runCatching { connection.call("Target.closeTarget", mapOf("targetId" to it)) } }
            }
        }
    }

    /**
     * 从唯一的战网账号页面读取中国区身份；网页脚本前后核对账号，拒绝采集期间身份不一致的结果。
     */
    fun account(browser: AuthBrowserRuntime.Browser): AuthAccount {
        val endpoint = browser.endpoint
        fun accountPage(url: String) = runCatching {
            val uri =
                URI(url); uri.scheme == "https" && uri.host == "account.battlenet.com.cn" && uri.port in listOf(-1, 443)
        }.getOrDefault(false)

        val value: JsonNode
        if (browser.type == BrowserTypeEnum.FIREFOX) {
            AuthBrowserConnection(endpoint.replace("http:", "ws:") + "/session", endpoint).use { connection ->
                connection.call(
                    "session.new",
                    mapOf("capabilities" to mapOf("alwaysMatch" to mapOf("browserName" to "firefox")))
                )
                try {
                    val contexts = connection.call("browsingContext.getTree").path("contexts")
                        .filter { accountPage(it.path("url").asText()) }
                    if (contexts.size != 1) AuthTransport.fail("ACCOUNT_PAGE_REQUIRED")
                    val result = connection.call(
                        "script.evaluate", mapOf(
                            "expression" to
                                    ("(async()=>JSON.stringify(await " + accountExpression + "))()"),
                            "target" to mapOf("context" to contexts.single().path("context").asText()),
                            "awaitPromise" to true
                        )
                    )
                    if (result.path("type").asText() != "success") AuthTransport.fail("ACCOUNT_IDENTITY_UNAVAILABLE")
                    value = mapper.readTree(result.path("result").path("value").asText())
                } finally {
                    runCatching { connection.call("session.end") }
                }
            }
        } else {
            val tabs = AuthTransport.json(endpoint + "/json/list")
                .filter { it.path("type").asText() == "page" && accountPage(it.path("url").asText()) }
            if (tabs.size != 1) AuthTransport.fail("ACCOUNT_PAGE_REQUIRED")
            AuthBrowserConnection(tabs.single().path("webSocketDebuggerUrl").asText(), endpoint).use {
                val result = it.call(
                    "Runtime.evaluate",
                    mapOf("expression" to accountExpression, "awaitPromise" to true, "returnByValue" to true)
                )
                if (result.has("exceptionDetails")) AuthTransport.fail("ACCOUNT_IDENTITY_UNAVAILABLE")
                value = result.path("result").path("value")
            }
        }
        if (!value.path("authenticated").asBoolean()) AuthTransport.fail("ACCOUNT_LOGIN_REQUIRED")
        val id = value.path("accountId").asText()
        if (!value.path("safeId")
                .asBoolean() || !id.matches(Regex("[1-9][0-9]{0,19}"))
        ) AuthTransport.fail("ACCOUNT_ID_INVALID")
        val tag = value.path("battleTag").asText()
        if (!tag.matches(Regex(".+#[0-9]+"))) AuthTransport.fail("BATTLE_TAG_UNAVAILABLE")
        if (value.path("region").asText() != "CN") AuthTransport.fail("ACCOUNT_REGION_UNSUPPORTED")
        return AuthAccount(id, tag, "CN")
    }
}

internal class AuthCookie(
    val name: String, val value: String, val domain: String, val path: String = "/",
    val secure: Boolean = false, val expires: Long = -1
)

/**
 * 快捷登录凭证与采集时核对的战网身份。
 */
internal class AuthSession(
    val aid: Any,
    val deviceId: String,
    val userAgent: String,
    var cookies: MutableList<AuthCookie>
) {
    var account: AuthAccount? = null
}

internal data class AuthAccount(val accountId: String, val battleTag: String?, val region: String)
