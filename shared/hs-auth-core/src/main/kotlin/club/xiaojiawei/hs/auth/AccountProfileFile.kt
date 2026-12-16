package club.xiaojiawei.hs.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant

/**
 * 账号资料文件
 * @author 肖嘉威
 * @date 2026/12/3 09:51
 */
@Serializable
data class AccountProfileFile(
    val profileId: String,
    val version: Int = VERSION,
    val displayName: String? = null,
    val createdAt: String? = null,
    val battleTag: String? = null,
    val accountId: String? = null,
    val region: String? = null,
    val registration: String? = null,
) {
    fun requireComplete() {
        require(version == VERSION) { "账号元数据格式不受支持" }
        require(accountId != null && AccountProfileIdentity.isValidAccountId(accountId)) { "账号 ID 无效" }
        require(battleTag != null && battleTag.matches(Regex(".+#[0-9]+"))) { "BattleTag 无效" }
        require(region == AccountProfileIdentity.SUPPORTED_REGION) { "仅支持中国区账号" }
        Instant.parse(createdAt)
    }

    companion object {
        const val FILE_NAME = "hs-login-profile.json"
        const val VERSION = 1
        const val MAX_BYTES = 64 * 1024
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }

        fun decode(bytes: ByteArray): AccountProfileFile = json.decodeFromString(bytes.decodeToString())

        fun read(directory: Path): AccountProfileFile = decode(Files.readAllBytes(directory.resolve(FILE_NAME)))

        fun write(directory: Path, profile: AccountProfileFile) =
            writeAccountFile(directory.resolve(FILE_NAME), encode(profile))

        fun encode(profile: AccountProfileFile): ByteArray = json.encodeToString(profile).encodeToByteArray()
    }
}

internal fun writeAccountFile(file: Path, bytes: ByteArray) {
    val staging = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
    try {
        Files.write(staging, bytes)
        Files.move(staging, file, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(staging)
    }
}
