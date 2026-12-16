package club.xiaojiawei.hs.app.auth

import club.xiaojiawei.hs.auth.AuthSessionFile
import club.xiaojiawei.hs.auth.AuthSessionFileCodec
import club.xiaojiawei.hs.auth.StoredAuthAccount
import club.xiaojiawei.hs.auth.StoredAuthCookie
import club.xiaojiawei.hs.auth.StoredAuthSession
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * 可迁移的战网登录会话存储
 * @author 肖嘉威
 * @date 2026/11/9 10:29
 */
internal class AuthSessionStore {
    fun load(profile: LoginProfile, metadata: LoginProfileInfo): AuthSession {
        val session = readSession(profile, metadata)
        if (session.isExpired()) throw AuthException(AuthErrorCodeEnum.SESSION_EXPIRED)
        return session.toAuthSession()
    }

    fun readProfileInfo(profile: LoginProfile, metadata: LoginProfileInfo): LoginProfileInfo {
        val session = readSession(profile, metadata)
        return metadata.copy(
            invalidReason = AuthErrorCodeEnum.SESSION_EXPIRED.takeIf { session.isExpired() },
            sessionExpiresAt = session.credentialExpiresAt(),
        )
    }

    private fun readSession(profile: LoginProfile, metadata: LoginProfileInfo): StoredAuthSession {
        val file = file(profile)
        if (!Files.isRegularFile(file)) throw AuthException(AuthErrorCodeEnum.SESSION_REQUIRED)
        val stored = try {
            val bytes = Files.readAllBytes(file)
            if (bytes.size < 4 + 12 + 16) throw AuthException(AuthErrorCodeEnum.SESSION_INVALID)
            val buffer = ByteBuffer.wrap(bytes)
            if (buffer.int != AuthSessionFileCodec.VERSION) throw AuthException(AuthErrorCodeEnum.SESSION_VERSION_UNSUPPORTED)
            AuthSessionFileCodec.decode(buffer, ByteBuffer.allocate(4).putInt(AuthSessionFileCodec.VERSION).array())
        } catch (error: AuthException) {
            throw error
        } catch (_: Exception) {
            throw AuthException(AuthErrorCodeEnum.SESSION_INVALID)
        }
        val session = stored.session
        val account = session.account
        if (stored.profileId != profile.profileId || account == null ||
            account.accountId != metadata.accountId || account.region != metadata.region
        )
            throw AuthException(AuthErrorCodeEnum.SESSION_ACCOUNT_MISMATCH)
        if ((session.aid !is String && session.aid !is Int && session.aid !is Long) ||
            session.aid.toString().isBlank() || session.deviceId.isBlank() || session.userAgent.isBlank() ||
            listOf(session.deviceId, session.userAgent).any { '\r' in it || '\n' in it } ||
            session.cookies.any { cookie ->
                cookie.name.isBlank() || cookie.domain.isBlank() || !cookie.path.startsWith("/") ||
                        listOf(cookie.name, cookie.value, cookie.domain, cookie.path).any { '\r' in it || '\n' in it }
            }
        ) throw AuthException(AuthErrorCodeEnum.SESSION_INVALID)
        return session
    }

    private fun StoredAuthSession.isExpired(): Boolean {
        val credentials = cookies.filter { it.name in CREDENTIAL_COOKIES }
        val now = Instant.now().epochSecond
        return credentials.isEmpty() || credentials.any { it.expires in 1L..now }
    }

    fun save(profile: LoginProfile, session: AuthSession) {
        val encoded = AuthSessionFileCodec.encodeFile(AuthSessionFile(profile.profileId, session.toStoredSession()))
        AuthSessionFileCodec.write(file(profile).parent, encoded)
    }

    fun invalidate(profile: LoginProfile) {
        Files.deleteIfExists(file(profile))
    }

    private fun StoredAuthSession.toAuthSession() = AuthSession(
        aid, deviceId, userAgent,
        cookies.mapTo(mutableListOf()) { AuthCookie(it.name, it.value, it.domain, it.path, it.secure, it.expires) },
    ).also { restored ->
        restored.account = account?.let { AuthAccount(it.accountId, it.battleTag, it.region) }
    }

    private fun AuthSession.toStoredSession() = StoredAuthSession(
        aid, deviceId, userAgent,
        cookies.map { StoredAuthCookie(it.name, it.value, it.domain, it.path, it.secure, it.expires) },
        account?.let { StoredAuthAccount(it.accountId, it.battleTag, it.region) },
    )

    companion object {
        const val FILE_NAME = AuthSessionFileCodec.FILE_NAME
        private val CREDENTIAL_COOKIES = setOf("OAUTH_SDK_USER_TOKEN", "OAUTH_SDK_DEV_ACCOUNTS")

        private fun file(profile: LoginProfile): Path = Path.of(profile.profileRoot, profile.profileId, FILE_NAME)
    }
}
