package club.xiaojiawei.hs.auth

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.file.Path
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 登录会话文件的加密封装和 JSON 编解码
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
object AuthSessionFileCodec {
    const val FILE_NAME = "hs-auth-session.bin"
    const val VERSION = 1
    const val MAX_BYTES = 1024 * 1024
    private const val NONCE_LENGTH = 12
    private val key = SecretKeySpec(
        hex("a4d9ed9e87b037fc0ec54755612adc2fe82039a75bd4711268f33a9256c1e04b"),
        "AES",
    )
    private val random = SecureRandom()
    private val json = Json { encodeDefaults = true }
    private val jsonIgnoringUnknownKeys = Json { ignoreUnknownKeys = true }

    fun encodeFile(value: AuthSessionFile): ByteArray = encode(value, header())

    fun decodeFile(bytes: ByteArray): AuthSessionFile {
        val buffer = ByteBuffer.wrap(bytes)
        require(bytes.size >= Int.SIZE_BYTES + NONCE_LENGTH + 16) { "登录会话长度无效" }
        require(buffer.int == VERSION) { "登录会话格式不受支持" }
        return decode(buffer, header(), ignoreUnknownKeys = true)
    }

    fun write(directory: Path, bytes: ByteArray) = writeAccountFile(directory.resolve(FILE_NAME), bytes)

    private fun header(): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(VERSION).array()

    fun encode(value: AuthSessionFile, header: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_LENGTH).also(random::nextBytes)
        val encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, header).doFinal(json.encodeToString(value).encodeToByteArray())
        return header + nonce + encrypted
    }

    /**
     * 从宿主已读取文件头的缓冲区解码剩余内容。
     */
    fun decode(input: ByteBuffer, header: ByteArray, ignoreUnknownKeys: Boolean = false): AuthSessionFile {
        val nonce = ByteArray(NONCE_LENGTH).also(input::get)
        val encrypted = ByteArray(input.remaining()).also(input::get)
        val payload = cipher(Cipher.DECRYPT_MODE, nonce, header).doFinal(encrypted).decodeToString()
        val decoder = if (ignoreUnknownKeys) jsonIgnoringUnknownKeys else json
        return try {
            decoder.decodeFromString<AuthSessionFile>(payload)
        } catch (_: SerializationException) {
            throw IllegalArgumentException("登录会话内容无效")
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray, header: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, nonce))
            updateAAD(header)
        }

    private fun hex(value: String): ByteArray = ByteArray(value.length / 2) { index ->
        value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}
