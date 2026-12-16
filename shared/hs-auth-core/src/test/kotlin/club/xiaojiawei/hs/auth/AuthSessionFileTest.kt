package club.xiaojiawei.hs.auth

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import javax.crypto.AEADBadTagException

/**
 * 验证离线会话文件读写、损坏拒绝及到期时间
 * @author 肖嘉威
 * @date 2026/12/16 00:13
 */
class AuthSessionFileTest {
    private fun session(aid: Any, value: String, expires: Long = -1) = StoredAuthSession(
        aid, "设备 甲", "test", listOf(
            StoredAuthCookie("OAUTH_SDK_USER_TOKEN", value, "example.invalid", secure = true, expires = expires),
            StoredAuthCookie("other", "", "example.invalid", expires = 1)
        )
    )

    @Test
    fun roundTripsProfileAndSessionThroughTemporaryDirectory(@TempDir root: Path) {
        val path = Files.createDirectory(root.resolve("测试 会话"))
        val profile = AccountProfileFile("sample", displayName = "示例 甲")
        AccountProfileFile.write(path, profile)
        assertEquals(profile, AccountProfileFile.read(path))
        val file = path.resolve(AuthSessionFileCodec.FILE_NAME)
        for (aid in listOf("001", 42, Long.MAX_VALUE)) {
            val encoded = AuthSessionFileCodec.encodeFile(AuthSessionFile(profile.profileId, session(aid, "fixture")))
            AuthSessionFileCodec.write(path, encoded)
            val decoded = AuthSessionFileCodec.decodeFile(Files.readAllBytes(file))
            assertEquals(profile.profileId, decoded.profileId)
            assertEquals(aid, decoded.session.aid)
            assertEquals("设备 甲", decoded.session.deviceId)
            val cookie = decoded.session.cookies.first()
            assertEquals("fixture", cookie.value)
            assertTrue(cookie.secure)
        }
        assertEquals(2L, Files.list(path).use { it.count() })
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 15, 31])
    fun rejectsTruncatedEnvelope(length: Int) {
        assertThrows(IllegalArgumentException::class.java) { AuthSessionFileCodec.decodeFile(ByteArray(length)) }
    }

    @Test
    fun rejectsCorruptPayload() {
        val bytes = AuthSessionFileCodec.encodeFile(AuthSessionFile("sample", session(1, "")))
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { AuthSessionFileCodec.decodeFile(bytes) }
    }

    @Test
    fun displaysEarliestKnownExpiry() {
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"exp":200}""".toByteArray())
        assertEquals(Instant.ofEpochSecond(200), session(1, "a.$payload.b", 300).credentialExpiresAt())
        assertEquals(Instant.ofEpochSecond(100), session(1, "a.$payload.b", 100).credentialExpiresAt())
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "invalid", "a.!.b", "a.e30.b"])
    fun malformedOrIncompleteClaimsCannotInventExpiry(value: String) {
        assertNull(session(1, value).credentialExpiresAt())
        assertEquals(Instant.ofEpochSecond(123), session(1, value, 123).credentialExpiresAt())
    }
}
