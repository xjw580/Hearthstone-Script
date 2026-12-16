package club.xiaojiawei.hs.app.auth

import club.xiaojiawei.hs.auth.AccountProfileFile
import club.xiaojiawei.hs.auth.AccountProfileIdentity
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.util.UUID

/**
 * 本地战网登录配置目录读取
 * @author 肖嘉威
 * @date 2026/11/8 20:59
 */
object BattleNetProfiles {
    private const val METADATA_FILE_NAME = AccountProfileFile.FILE_NAME
    private val profileIdPattern = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}")

    internal fun validate(profileRoot: String) {
        if (profileRoot.any { it == '\r' || it == '\n' || it == '"' } ||
            !runCatching { Path.of(profileRoot).isAbsolute }.getOrDefault(false)
        ) throw AuthException(AuthErrorCodeEnum.INVALID_PROFILEROOT)
    }

    /**
     * 扫描账号元数据；没有元数据的目录不属于登录配置。
     */
    fun list(profileRoot: String): List<LoginProfileInfo> {
        validate(profileRoot)
        val root = Path.of(profileRoot).normalize()
        val result = mutableListOf<LoginProfileInfo>()
        if (Files.notExists(root)) return result
        Files.list(root).use { entries ->
            entries.filter { Files.isDirectory(it, NOFOLLOW_LINKS) && profileIdPattern.matches(it.fileName.toString()) }
                .sorted().forEach { directory ->
                    try {
                        result.add(readDirectory(LoginProfile(root.toString(), directory.fileName.toString())))
                    } catch (error: AuthException) {
                        if (error.code != AuthErrorCodeEnum.PROFILE_NOT_RECOGNIZED) throw error
                    }
                }
        }
        return result
    }

    fun read(profile: LoginProfile): LoginProfileInfo {
        return readDirectory(profile)
    }

    fun rename(profile: LoginProfile, name: String): LoginProfileInfo {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 100) throw AuthException(AuthErrorCodeEnum.INVALID_DISPLAY_NAME)
        save(profile, load(profile).copy(displayName = trimmed))
        return read(profile)
    }

    internal fun create(profileRoot: String, name: String): LoginProfile {
        validate(profileRoot)
        val trimmed = name.trim()
        if (trimmed.length > 100) throw AuthException(AuthErrorCodeEnum.INVALID_DISPLAY_NAME)
        val profile = LoginProfile(
            profileRoot,
            UUID.randomUUID().toString()
        )
        Files.createDirectories(Path.of(profile.profileRoot))
        Files.createDirectory(Path.of(profile.profileRoot, profile.profileId))
        save(
            profile, LoginProfileMetadata(
                profileId = profile.profileId,
                displayName = trimmed.takeIf { it.isNotEmpty() },
                createdAt = Instant.now().toString(),
            )
        )
        return profile
    }

    /**
     * 序列化账号配置后原子替换文件。
     */
    internal fun save(profile: LoginProfile, metadata: LoginProfileMetadata) {
        val directory = Path.of(profile.profileRoot, profile.profileId)
        AccountProfileFile.write(directory, metadata)
    }

    internal fun load(profile: LoginProfile): LoginProfileMetadata {
        validate(profile.profileRoot)
        if (!profileIdPattern.matches(profile.profileId)) throw AuthException(AuthErrorCodeEnum.INVALID_PROFILE_ID)
        val directory = Path.of(profile.profileRoot, profile.profileId)
        if (Files.notExists(directory, NOFOLLOW_LINKS)) throw AuthException(AuthErrorCodeEnum.PROFILE_NOT_FOUND)
        if (!Files.isDirectory(
                directory,
                NOFOLLOW_LINKS
            )
        ) throw AuthException(AuthErrorCodeEnum.INVALID_PROFILE_DIRECTORY)
        val metadataFile = directory.resolve(METADATA_FILE_NAME)
        if (Files.notExists(metadataFile)) throw AuthException(AuthErrorCodeEnum.PROFILE_NOT_RECOGNIZED)
        val metadata = try {
            AccountProfileFile.read(directory)
        } catch (_: Exception) {
            throw AuthException(AuthErrorCodeEnum.PROFILE_METADATA_INVALID)
        }
        if (metadata.profileId != profile.profileId) throw AuthException(AuthErrorCodeEnum.PROFILE_METADATA_INVALID)
        return metadata
    }

    internal fun remove(profile: LoginProfile) {
        read(profile)
        val directory = Path.of(profile.profileRoot, profile.profileId).toAbsolutePath().normalize()
        Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
            override fun visitFile(
                file: Path,
                attributes: BasicFileAttributes
            ): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                if (error != null) throw error
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /**
     * 核对账号身份元数据和会话文件；此处不验证凭证是否仍被服务端接受。
     */
    private fun readDirectory(profile: LoginProfile): LoginProfileInfo {
        val directory = Path.of(profile.profileRoot, profile.profileId)
        val metadata = load(profile)
        val accountId = metadata.accountId
        val region = metadata.region
        val invalidReason = when {
            accountId == null -> AuthErrorCodeEnum.ACCOUNT_ID_REQUIRED
            !AccountProfileIdentity.isValidAccountId(accountId) -> AuthErrorCodeEnum.ACCOUNT_ID_INVALID
            region != AccountProfileIdentity.SUPPORTED_REGION -> AuthErrorCodeEnum.ACCOUNT_REGION_UNSUPPORTED
            !Files.isRegularFile(directory.resolve(AuthSessionStore.FILE_NAME)) -> AuthErrorCodeEnum.SESSION_REQUIRED
            else -> null
        }
        return LoginProfileInfo(
            profile = profile.copy(profileRoot = Path.of(profile.profileRoot).normalize().toString()),
            displayName = metadata.displayName?.takeIf { it.isNotEmpty() }
                ?: metadata.battleTag?.takeIf { it.isNotEmpty() } ?: profile.profileId,
            createdAt = metadata.createdAt,
            battleTag = metadata.battleTag,
            accountId = accountId,
            region = region,
            invalidReason = invalidReason,
        )
    }
}
