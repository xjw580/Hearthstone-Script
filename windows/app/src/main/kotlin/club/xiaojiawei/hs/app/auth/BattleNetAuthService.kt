package club.xiaojiawei.hs.app.auth

import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.putObject
import club.xiaojiawei.hs.auth.AccountProfileArchive
import java.time.Duration
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.sun.jna.platform.win32.User32
import com.sun.jna.ptr.IntByReference
import java.io.Closeable
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * 账号配置管理与战网登录服务生命周期
 * @author 肖嘉威
 * @date 2026/11/8 18:07
 */
object BattleNetAuthService : Closeable {
    private val mapper = jacksonObjectMapper()
    private var manager: AuthManager? = null
    private val listeners = CopyOnWriteArrayList<(AuthEvent) -> Unit>()

    /**
     * 读取软件保存的浏览器选项和配置选择。
     */
    fun settings(): LoginSettings =
        mapper.readValue(ConfigUtil.getString(ConfigEnum.BATTLE_NET_LOGIN), LoginSettings::class.java)

    /**
     * 保存调用方指定的目录及配置。
     */
    @Synchronized
    fun save(settings: LoginSettings) {
        ConfigEnum.BATTLE_NET_LOGIN.putObject(settings)
    }

    @Synchronized
    private fun connection(): AuthManager = manager ?: AuthManager(
        emit = { event -> listeners.forEach { listener -> runCatching { listener(event) } } }).also { manager = it }

    fun listProfiles(profileRoot: String): List<LoginProfileInfo> =
        BattleNetProfiles.list(profileRoot).map { readProfile(it.profile) }.sortedBy { it.displayName }

    fun readProfile(profile: LoginProfile): LoginProfileInfo {
        val info = BattleNetProfiles.read(profile)
        if (!info.valid) return info
        return try {
            AuthSessionStore().readProfileInfo(profile, info)
        } catch (error: AuthException) {
            info.copy(invalidReason = error.code)
        }
    }
    fun profileIdentity(profile: LoginProfile): Any {
        val info = runCatching { BattleNetProfiles.read(profile) }.getOrNull()
        return if (info?.accountId != null && info.region != null) info.accountId to info.region else profile
    }

    fun renameProfile(profile: LoginProfile, name: String): LoginProfileInfo = BattleNetProfiles.rename(profile, name)

    internal fun overwriteProfileArchive(root: Path, prepared: AccountProfileArchive.PreparedImport) {
        connection().overwriteProfileArchive(root, prepared)
    }

    fun deleteProfile(profile: LoginProfile) {
        connection().remove(profile)
        val saved = settings()
        if (saved.selected == profile) save(saved.copy(enabled = false, selected = null))
    }

    fun startNewLogin(options: BrowserOptions, name: String): AuthOperation =
        connection().startNew(options, name)

    fun resumeProfileLogin(profile: LoginProfile, options: BrowserOptions): AuthOperation =
        connection().resume(profile, options)

    fun completeNewLogin(operationId: String): AuthOperation =
        connection().complete(operationId)

    fun getOperation(operationId: String): AuthOperation = connection().get(operationId)
    fun cancelOperation(operationId: String): AuthOperation = connection().cancel(operationId)

    /**
     * 获取战网窗口所属进程。
     */
    fun battleNetPid(): Int {
        val hwnd = listOf(
            ScriptStatus.platformHWND,
            GameUtil.findPlatformHWND(),
            GameUtil.findLoginPlatformHWND(),
        ).firstOrNull { it != null && User32.INSTANCE.IsWindow(it) }
            ?: throw AuthException(AuthErrorCodeEnum.CLIENT_NOT_RUNNING)
        val pid = IntByReference()
        User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid)
        return pid.value
    }

    /**
     * 绑定战网进程并等待注入模块通过 IPC 报告初始化结果。
     */
    fun bind(battleNetPid: Int) {
        val connection = connection()
        InjectionManager.ensurePlatformConnected(
            pid = battleNetPid,
            bind = { connection.bind(battleNetPid).attached },
            awaitInitialized = { connection.awaitInitialized(battleNetPid, Duration.ofSeconds(10)) },
            unbind = { connection.unbind(battleNetPid) },
        )
    }

    /**
     * 选择指定配置；准备失败时不会继续使用旧账号。
     * 此调用同步等待后台准备结果，最多轮询约 45 秒，不应在 JavaFX 应用线程执行。
     */
    fun selectProfile(battleNetPid: Int, profile: LoginProfile, checkCurrent: () -> Unit = {}): AuthOperation {
        val metadata = readProfile(profile)
        if (!metadata.valid) throw AuthException(metadata.invalidReason ?: AuthErrorCodeEnum.ACCOUNT_ID_REQUIRED)
        bind(battleNetPid)
        checkCurrent()
        val operation = connection().select(battleNetPid, profile)
        val id = operation.operationId
        try {
            repeat(180) {
                checkCurrent()
                val state = getOperation(id)
                when (state.status) {
                    OperationStatusEnum.READY -> return state
                    OperationStatusEnum.FAILED, OperationStatusEnum.CANCELLED ->
                        throw AuthException(state.error ?: AuthError(AuthErrorCodeEnum.SELECTION_CANCELLED))
                    else -> Unit
                }
                Thread.sleep(250)
            }
            throw AuthException(AuthErrorCodeEnum.SELECTION_TIMEOUT)
        } catch (error: Exception) {
            runCatching { cancelOperation(id) }
            throw error
        }
    }

    fun getSelectedProfile(battleNetPid: Int): SelectedProfile =
        connection().selected(battleNetPid)

    /**
     * 只保存软件中的配置选择，不启动登录服务或操作战网。
     */
    fun chooseProfile(profile: LoginProfile) {
        val metadata = readProfile(profile)
        if (!metadata.valid) throw AuthException(metadata.invalidReason ?: AuthErrorCodeEnum.ACCOUNT_ID_REQUIRED)
        save(
            settings().copy(
                enabled = true, selected = profile, profileRoot = profile.profileRoot
            )
        )
    }

    /**
     * 读取客户端当前账号，不绑定或注入战网。
     */
    fun currentAccount(battleNetPid: Int): ClientAccount =
        connection().currentAccount(battleNetPid)

    internal fun awaitAccount(battleNetPid: Int, checkCurrent: () -> Unit): ClientAccount =
        connection().awaitAccount(battleNetPid, checkCurrent = checkCurrent)

    /**
     * 运行时核对身份，仅在需要登录时读取保存的会话并绑定客户端。
     */
    fun loginProfile(battleNetPid: Int, profile: LoginProfile, checkCurrent: () -> Unit = {}): ClientLoginResult {
        checkCurrent()
        val metadata = readProfile(profile)
        if (!metadata.valid) throw AuthException(metadata.invalidReason ?: AuthErrorCodeEnum.ACCOUNT_ID_REQUIRED)
        val current = awaitAccount(battleNetPid, checkCurrent)
        if (current.state == ClientAccountStateEnum.LOGGED_IN &&
            current.accountId == metadata.accountId &&
            current.region == metadata.region
        ) {
            return ClientLoginResult(skipped = true)
        }
        return switchProfile(battleNetPid, profile, checkCurrent)
    }

    internal fun switchProfile(battleNetPid: Int, profile: LoginProfile, checkCurrent: () -> Unit): ClientLoginResult {
        checkCurrent()
        selectProfile(battleNetPid, profile, checkCurrent)
        checkCurrent()
        return loginSelected(battleNetPid, true, checkCurrent)
    }

    /**
     * 使用已准备的配置登录，切换账号时先退出客户端当前账号。
     * 同步等待客户端身份核对结果，不能仅凭 HTTP 回调已提交判断登录成功。
     */
    fun loginSelected(battleNetPid: Int, switchAccount: Boolean = false, checkCurrent: () -> Unit = {}): ClientLoginResult {
        checkCurrent()
        val operation = connection().startClient(battleNetPid, switchAccount)
        val id = operation.operationId
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(160)
            while (System.nanoTime() < deadline) {
                checkCurrent()
                val state = getOperation(id)
                when (state.status) {
                    OperationStatusEnum.CLIENT_READY -> return ClientLoginResult(state.skipped)
                    OperationStatusEnum.FAILED, OperationStatusEnum.CANCELLED ->
                        throw AuthException(state.error ?: AuthError(AuthErrorCodeEnum.CLIENT_LOGIN_CANCELLED))

                    else -> Unit
                }
                Thread.sleep(250)
            }
            throw AuthException(AuthErrorCodeEnum.CLIENT_LOGIN_TIMEOUT)
        } catch (error: Exception) {
            runCatching { cancelOperation(id) }
            throw error
        }
    }

    fun cancelAndAwait(pid: Int) {
        val existing = manager ?: return
        existing.cancelClientTasks(pid)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (existing.clientTasksRunning(pid)) {
            if (System.nanoTime() >= deadline) throw IllegalStateException("旧战网登录任务尚未结束")
            Thread.sleep(50)
        }
    }

    fun clearSelection(battleNetPid: Int): SelectedProfile =
        connection().clear(battleNetPid)

    /**
     * 启动链使用软件已选择的配置。
     */
    fun loginConfigured(): Boolean {
        val settings = settings()
        val profile = settings.selected ?: return false
        if (!settings.enabled) return false
        val pid = battleNetPid()
        loginProfile(pid, profile)
        return true
    }

    /**
     * 订阅认证状态事件；回调在事件产生线程同步执行，界面订阅者须自行切换到 JavaFX 线程。
     * 关闭返回的句柄仅取消该订阅，不关闭认证服务。
     */
    fun subscribe(listener: (AuthEvent) -> Unit): Closeable {
        listeners.add(listener)
        return Closeable { listeners.remove(listener) }
    }

    @Synchronized
    override fun close() {
        try {
            manager?.close()
        } finally {
            manager = null
        }
    }
}

/**
 * 调用方指定的浏览器和配置根目录
 * @author 肖嘉威
 * @date 2026/11/8 18:07
 */
data class BrowserOptions(val browser: BrowserTypeEnum, val browserPath: String, val profileRoot: String)

/**
 * 可选择的账号配置
 * @author 肖嘉威
 * @date 2026/11/8 18:07
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class LoginProfile(
    val profileRoot: String,
    val profileId: String
)

/**
 * 软件保存的登录选择
 * @author 肖嘉威
 * @date 2026/11/8 18:07
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class LoginSettings(
    val enabled: Boolean = false,
    val browser: BrowserTypeEnum = BrowserTypeEnum.CHROME,
    val profileRoot: String = DATA_DIR.resolve("credentials").toAbsolutePath().normalize().toString(),
    val selected: LoginProfile? = null,
)
