package club.xiaojiawei.hs.auth

import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 账号配置 ZIP 导入与导出
 * @author 肖嘉威
 * @date 2026/12/3 09:51
 */
object AccountProfileArchive {
    private val profileIdPattern = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")

    @Synchronized
    fun export(directory: Path, output: OutputStream) {
        val files = listOf(AccountProfileFile.FILE_NAME, AuthSessionFileCodec.FILE_NAME)
        val contents = files.map { name ->
            val file = directory.resolve(name)
            require(Files.isRegularFile(file, NOFOLLOW_LINKS)) { "配置缺少 $name" }
            Files.readAllBytes(file)
        }
        ZipOutputStream(output).use { archive ->
            files.zip(contents).forEach { (name, bytes) ->
                archive.putNextEntry(ZipEntry(name))
                archive.write(bytes)
                archive.closeEntry()
            }
        }
    }

    /**
     * 校验配置包，保留原始文件供确认后写入。
     */
    fun prepareImport(input: InputStream): PreparedImport {
        val contents = read(input)
        val profile = AccountProfileFile.decode(contents.metadata)
        require(profileIdPattern.matches(profile.profileId)) { "profileId 无效" }
        profile.requireComplete()
        val stored = AuthSessionFileCodec.decodeFile(contents.session)
        require(stored.profileId == profile.profileId) { "配置元数据与登录会话不匹配" }
        val account = stored.session.account
        require(account != null && account.accountId == profile.accountId && account.region == profile.region) {
            "配置账号身份不匹配"
        }
        return PreparedImport(profile, contents.metadata, contents.session)
    }

    fun importProfile(root: Path, input: InputStream): AccountProfileFile =
        importProfile(root, prepareImport(input))

    /**
     * 写入已校验的配置包；同 ID 已存在时须显式允许覆盖。
     */
    @Synchronized
    fun importProfile(root: Path, prepared: PreparedImport, overwrite: Boolean = false): AccountProfileFile {
        val profile = prepared.profile
        val destination = root.resolve(profile.profileId)
        val exists = !Files.notExists(destination, NOFOLLOW_LINKS)
        if (exists && !overwrite) {
            val metadata = if (Files.isDirectory(destination, NOFOLLOW_LINKS) &&
                Files.isRegularFile(destination.resolve(AccountProfileFile.FILE_NAME), NOFOLLOW_LINKS)
            ) runCatching { AccountProfileFile.read(destination) }.getOrNull() else null
            throw ProfileExists(
                metadata?.displayName?.takeIf { it.isNotBlank() }
                    ?: metadata?.battleTag?.takeIf { it.isNotBlank() } ?: profile.profileId,
            )
        }
        if (exists) require(Files.isDirectory(destination, NOFOLLOW_LINKS)) { "无法覆盖账号配置目录" }
        val pending = root.resolve(".pending")
        Files.createDirectories(pending)
        val transfer = Files.createTempDirectory(pending, "account-")
        val original = transfer.resolve("original")
        var installed = false
        try {
            val staging = Files.createDirectory(transfer.resolve("incoming"))
            Files.write(staging.resolve(AccountProfileFile.FILE_NAME), prepared.metadata)
            Files.write(staging.resolve(AuthSessionFileCodec.FILE_NAME), prepared.session)
            if (exists) Files.move(destination, original)
            try {
                Files.move(staging, destination)
                installed = true
            } catch (failure: Exception) {
                if (exists) try {
                    Files.move(original, destination)
                } catch (restoreFailure: Exception) {
                    failure.addSuppressed(restoreFailure)
                    throw java.io.IOException("无法恢复原账号配置，已保留原文件", failure)
                }
                throw failure
            }
        } finally {
            if (installed || Files.notExists(original, NOFOLLOW_LINKS)) runCatching {
                Files.walk(transfer).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                }
            }
        }
        return profile
    }

    /**
     * 已校验但尚未写入的配置包。
     */
    class PreparedImport internal constructor(
        val profile: AccountProfileFile,
        internal val metadata: ByteArray,
        internal val session: ByteArray,
    )

    /**
     * 同 ID 已存在，并提供待覆盖配置的名称。
     */
    class ProfileExists(val displayName: String) : IllegalArgumentException("账号配置已存在")

    private fun read(input: InputStream): Contents {
        var metadata: ByteArray? = null
        var session: ByteArray? = null
        ZipInputStream(input).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                when (entry.name.substringAfterLast('/')) {
                    AccountProfileFile.FILE_NAME -> {
                        require(metadata == null) { "配置包包含重复的 ${AccountProfileFile.FILE_NAME}" }
                        metadata = archive.readLimited(AccountProfileFile.MAX_BYTES)
                    }
                    AuthSessionFileCodec.FILE_NAME -> {
                        require(session == null) { "配置包包含重复的 ${AuthSessionFileCodec.FILE_NAME}" }
                        session = archive.readLimited(AuthSessionFileCodec.MAX_BYTES)
                    }
                }
                archive.closeEntry()
            }
        }
        return Contents(
            requireNotNull(metadata) { "配置包缺少 ${AccountProfileFile.FILE_NAME}" },
            requireNotNull(session) { "配置包缺少 ${AuthSessionFileCodec.FILE_NAME}" },
        )
    }

    private fun InputStream.readLimited(limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            require(output.size() + count <= limit) { "配置文件超过大小上限" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private data class Contents(val metadata: ByteArray, val session: ByteArray)
}
