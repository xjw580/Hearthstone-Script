package club.xiaojiawei.hs.auth

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.util.Base64

/**
 * 两端可交换的登录会话文件内容
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
@Serializable
class AuthSessionFile(val profileId: String, val session: StoredAuthSession)

@Serializable
class StoredAuthSession(
    @Serializable(with = SessionAidSerializer::class)
    val aid: Any,
    val deviceId: String,
    val userAgent: String,
    val cookies: List<StoredAuthCookie>,
    val account: StoredAuthAccount? = null,
) {
    /**
     * 返回用于状态提示的最早凭证到期时间。服务端仍负责确认会话是否有效。
     */
    fun credentialExpiresAt(): Instant? = cookies.asSequence()
        .filter { it.name == USER_TOKEN_COOKIE || it.name == "OAUTH_SDK_DEV_ACCOUNTS" }
        .flatMap { cookie ->
            sequenceOf(cookie.expires, if (cookie.name == USER_TOKEN_COOKIE) tokenExpiry(cookie.value) else null)
        }
        .filterNotNull()
        .filter { it in 1L..Long.MAX_VALUE / 1000 }
        .minOrNull()
        ?.let(Instant::ofEpochSecond)

    private fun tokenExpiry(value: String): Long? {
        val parts = value.split('.', limit = 4)
        if (parts.size != 3 || parts.any(String::isEmpty)) return null
        return runCatching {
            val claims =
                Json.parseToJsonElement(Base64.getUrlDecoder().decode(parts[1]).decodeToString()) as? JsonObject
            (claims?.get("exp") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        }.getOrNull()
    }

    private companion object {
        const val USER_TOKEN_COOKIE = "OAUTH_SDK_USER_TOKEN"
    }
}

@Serializable
class StoredAuthCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val secure: Boolean = false,
    val expires: Long = -1,
)

@Serializable
class StoredAuthAccount(val accountId: String, val battleTag: String? = null, val region: String)

internal object SessionAidSerializer : KSerializer<Any> {
    override val descriptor: SerialDescriptor = JsonPrimitive.serializer().descriptor

    override fun serialize(encoder: Encoder, value: Any) {
        val aid = when (value) {
            is String -> JsonPrimitive(value)
            is Int -> JsonPrimitive(value)
            is Long -> JsonPrimitive(value)
            else -> throw SerializationException("aid 类型无效")
        }
        (encoder as JsonEncoder).encodeJsonElement(aid)
    }

    override fun deserialize(decoder: Decoder): Any {
        val aid = (decoder as JsonDecoder).decodeJsonElement() as? JsonPrimitive
            ?: throw SerializationException("aid 类型无效")
        if (aid.isString) return aid.content
        aid.intOrNull?.let { return it }
        return aid.longOrNull ?: throw SerializationException("aid 类型无效")
    }
}
