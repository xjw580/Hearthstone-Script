package club.xiaojiawei.hs.app.auth

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.utils.UiAutomationException
import club.xiaojiawei.hs.auth.AccountProfileArchive
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 软件进程内的登录配置会话与账号切换调度
 * @author 肖嘉威
 * @date 2026/11/8 23:42
 */
internal class AuthManager(
    private val emit: (AuthEvent) -> Unit = {},
    private val ipcFactory: () -> AuthIpc = { AuthPipeServer() },
    private val processIdentity: (Int) -> String = AuthClientRuntime()::identity,
    private val current: (Int, Duration) -> ClientAccount = AuthClientRuntime()::current,
    private val control: (Int, Boolean) -> Boolean = AuthClientRuntime()::control,
    private val authenticate: (AuthSession, String) -> AuthSession = { session, url -> AuthHttpFlow(session).run(url) },
    private val sessionLoader: ((LoginProfile) -> AuthSession)? = null,
    private val verifyLogin: (Int, String, LocalDateTime) -> ClientAccount = AuthClientRuntime()::verifyLogin,
) : Closeable {
    /**
     * state 供轮询线程读取；状态写入在作业锁内协调，task 用于中断后台执行。
     */
    private class Job(val kind: AuthEventKindEnum, val pid: Int?, initial: AuthOperation) {
        @Volatile
        var state = initial

        @Volatile
        var task: Future<*>? = null

        @Volatile
        var running = false

        @Volatile
        var authentication: Job? = null
    }

    private class Client(val pid: Int, val identity: String) {
        lateinit var binding: AuthIpcBinding
        var attached = false
        var selected: Pair<LoginProfile, AuthSession>? = null
        var selection: Job? = null
        var login: Job? = null
        var ui: Job? = null
    }

    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val browsers = AuthBrowserRuntime()
    private val store = AuthSessionStore()
    private val jobs = ConcurrentHashMap<String, Job>()

    /**
     * 客户端绑定和选择状态通过管理器锁协调，耗时的会话导入与登录在虚拟线程执行。
     */
    private val clients = mutableMapOf<Int, Client>()
    private val consumed = mutableSetOf<String>()
    private var server: AuthIpc? = null

    @Volatile
    private var closed = false

    private fun key(profile: LoginProfile) = directory(profile)
    private fun directory(profile: LoginProfile) =
        Path.of(profile.profileRoot, profile.profileId).normalize().toString().lowercase()

    private fun client(pid: Int) = clients[pid] ?: AuthTransport.fail("CLIENT_NOT_BOUND")
    private fun check(client: Client) {
        if (closed) AuthTransport.fail("SERVICE_CLOSED")
        if (processIdentity(client.pid) != client.identity) AuthTransport.fail("CLIENT_PROCESS_CHANGED")
    }

    private fun job(
        kind: AuthEventKindEnum,
        profile: LoginProfile? = null,
        pid: Int? = null,
        status: OperationStatusEnum = OperationStatusEnum.PREPARING
    ): Job {
        if (closed) AuthTransport.fail("SERVICE_CLOSED")
        val job = Job(kind, pid, AuthOperation(UUID.randomUUID().toString(), status, profile))
        jobs[job.state.operationId] = job
        changed(job)
        return job
    }

    private fun changed(job: Job) =
        runCatching { emit(AuthEvent.OperationChanged(job.kind, job.state.status, job.state.error)) }.let { Unit }

    private fun update(job: Job, status: OperationStatusEnum, error: AuthError? = null, skipped: Boolean = false) {
        synchronized(job) {
            if (job.state.status in listOf(OperationStatusEnum.CANCELLED, OperationStatusEnum.FAILED)) return
            job.state = job.state.copy(status = status, error = error, skipped = skipped)
        }
        changed(job)
    }

    private fun failure(error: Exception, fallback: AuthErrorCodeEnum): AuthError =
        (error as? AuthException)?.error ?: AuthError(fallback)

    private fun active(job: Job?) = job != null && job.state.status !in setOf(
        OperationStatusEnum.READY, OperationStatusEnum.FAILED,
        OperationStatusEnum.CANCELLED, OperationStatusEnum.CLIENT_READY
    ) &&
            (job.kind == AuthEventKindEnum.LOGIN || job.state.status != OperationStatusEnum.CALLBACK_SUBMITTED)

    /**
     * 发布进程绑定，初始化结果由注入模块通过 IPC 返回。
     */
    @Synchronized
    fun bind(pid: Int): ClientBinding {
        if (closed) AuthTransport.fail("SERVICE_CLOSED")
        val identity = processIdentity(pid)
        clients[pid]?.let {
            if (it.identity != identity) AuthTransport.fail("CLIENT_PROCESS_CHANGED")
            return ClientBinding(it.attached)
        }
        val endpoint = server ?: ipcFactory().also { server = it }
        val client = Client(pid, identity)
        client.binding = endpoint.bind(ClientProcess(pid, identity)) { request -> submit(request) }
        clients[pid] = client
        return ClientBinding(false)
    }

    fun awaitInitialized(pid: Int, timeout: Duration): NativeInitialization {
        val client = synchronized(this) { client(pid) }
        val result = client.binding.awaitInitialized(timeout)
        if (result == NativeInitialization.Ready) synchronized(this) {
            check(client)
            if (clients[pid] !== client) AuthTransport.fail("CLIENT_NOT_BOUND")
            client.attached = true
            runCatching { emit(AuthEvent.ClientAttached) }
        }
        return result
    }

    fun currentAccount(pid: Int): ClientAccount = current(pid, CLIENT_IDENTITY_TIMEOUT)

    fun awaitAccount(pid: Int, allowLoginForm: Boolean = true, checkCurrent: () -> Unit = {}): ClientAccount {
        val deadline = System.nanoTime() + CLIENT_IDENTITY_TIMEOUT.toNanos()
        while (true) {
            checkCurrent()
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) break
            val account = current(pid, Duration.ofNanos(remaining))
            if (System.nanoTime() >= deadline) break
            if (account.state == ClientAccountStateEnum.LOGIN && allowLoginForm ||
                account.state == ClientAccountStateEnum.LOGGED_IN && account.accountId != null && account.region != null
            ) {
                return account
            }
            val delay = deadline - System.nanoTime()
            if (delay > 0) TimeUnit.NANOSECONDS.sleep(minOf(delay, TimeUnit.MILLISECONDS.toNanos(500)))
        }
        AuthTransport.fail("CLIENT_IDENTITY_TIMEOUT")
    }

    /**
     * 从账号目录读取完整凭证，登录操作不依赖浏览器。
     */
    private fun load(profile: LoginProfile): AuthSession {
        sessionLoader?.let { return it(profile) }
        val metadata = BattleNetProfiles.read(profile)
        if (!metadata.valid) throw AuthException(metadata.invalidReason!!)
        return store.load(profile, metadata)
    }

    fun startNew(options: BrowserOptions, name: String): AuthOperation {
        browsers.validate(options)
        return begin(BattleNetProfiles.create(options.profileRoot, name), options)
    }

    fun resume(profile: LoginProfile, options: BrowserOptions): AuthOperation {
        synchronized(this) { ensureProfileIdle(profile) }
        BattleNetProfiles.read(profile)
        return begin(profile, options)
    }

    private fun begin(profile: LoginProfile, options: BrowserOptions): AuthOperation {
        val job = job(AuthEventKindEnum.NEW_LOGIN, profile, status = OperationStatusEnum.OPENING)
        try {
            browsers.open(job.state.operationId, options)
            update(job, OperationStatusEnum.WAITING_FOR_LOGIN)
        } catch (error: Exception) {
            update(job, OperationStatusEnum.FAILED, failure(error, AuthErrorCodeEnum.BROWSER_START_FAILED))
        }
        return job.state
    }

    /**
     * 读取用户已登录的浏览器会话与账号身份，保存配置后再关闭登录浏览器。
     * 读取失败回到等待登录；关闭失败保留关闭阶段，重试时不重复采集凭证。
     */
    fun complete(id: String): AuthOperation {
        val job = jobs[id] ?: AuthTransport.fail("OPERATION_NOT_FOUND")
        val profile = job.state.profile ?: AuthTransport.fail("OPERATION_NOT_WAITING")
        synchronized(job) {
            if (job.kind != AuthEventKindEnum.NEW_LOGIN || job.state.status !in listOf(
                    OperationStatusEnum.WAITING_FOR_LOGIN,
                    OperationStatusEnum.CLOSING_BROWSER
                )
            )
                AuthTransport.fail("OPERATION_NOT_WAITING")
            if (job.state.status == OperationStatusEnum.WAITING_FOR_LOGIN) job.state =
                job.state.copy(status = OperationStatusEnum.READING_SESSION)
        }
        if (job.state.status == OperationStatusEnum.READING_SESSION) {
            try {
                val browser = browsers.get(id)
                val session = AuthBrowserSession.import(browser)
                val account = AuthBrowserSession.account(browser)
                synchronized(job) {
                    if (job.state.status == OperationStatusEnum.CANCELLED) return job.state
                    val metadata = BattleNetProfiles.load(profile)
                    if (metadata.accountId != null &&
                        (metadata.accountId != account.accountId || metadata.region != account.region)
                    ) throw AuthException(AuthErrorCodeEnum.ACCOUNT_MISMATCH)
                    session.account = account
                    store.save(profile, session)
                    BattleNetProfiles.save(
                        profile, BattleNetProfiles.load(profile).copy(
                            accountId = account.accountId,
                            battleTag = account.battleTag, region = account.region
                        )
                    )
                    update(job, OperationStatusEnum.CLOSING_BROWSER)
                }
            } catch (error: Exception) {
                update(job, OperationStatusEnum.WAITING_FOR_LOGIN, failure(error, AuthErrorCodeEnum.LOGIN_REQUIRED))
            }
        }
        if (job.state.status == OperationStatusEnum.CLOSING_BROWSER) {
            try {
                browsers.close(id); update(job, OperationStatusEnum.READY)
            } catch (error: Exception) {
                update(job, OperationStatusEnum.CLOSING_BROWSER, failure(error, AuthErrorCodeEnum.BROWSER_STOP_FAILED))
            }
        }
        return job.state
    }

    @Synchronized
    private fun ensureProfileIdle(profile: LoginProfile) {
        if (clients.values.any { active(it.selection) || active(it.login) || active(it.ui) })
            AuthTransport.fail("CLIENT_LOGIN_IN_PROGRESS")
        if (jobs.values.any {
                it.kind == AuthEventKindEnum.NEW_LOGIN && it.state.profile?.let(::directory) == directory(
                    profile
                ) && active(it)
            })
            AuthTransport.fail("PROFILE_IN_USE")
    }

    @Synchronized
    fun overwriteProfileArchive(root: Path, prepared: AccountProfileArchive.PreparedImport) {
        val profile = LoginProfile(root.toString(), prepared.profile.profileId)
        if (jobs.values.any { active(it) && it.state.profile?.let(::key) == key(profile) }) {
            AuthTransport.fail("PROFILE_IN_USE")
        }
        AccountProfileArchive.importProfile(root, prepared, overwrite = true)
        val selected = clients.values.filter { it.selected?.first?.let(::key) == key(profile) }
        if (selected.isNotEmpty()) {
            val session = runCatching { load(profile) }.getOrNull()
            selected.forEach { client ->
                client.selected = session?.let { profile to it }
            }
        }
    }

    @Synchronized
    fun remove(profile: LoginProfile) {
        BattleNetProfiles.read(profile)
        ensureProfileIdle(profile)
        clients.values.filter { it.selected?.first?.let(::directory) == directory(profile) }.forEach { clear(it.pid) }
        BattleNetProfiles.remove(profile)
        jobs.entries.removeIf { it.value.state.profile?.let(::directory) == directory(profile) }
    }

    /**
     * 先清空旧选择再异步准备会话；仅当作业仍是当前选择且未取消时发布结果。
     */
    @Synchronized
    fun select(pid: Int, profile: LoginProfile): AuthOperation {
        val metadata = BattleNetProfiles.read(profile)
        if (!metadata.valid) throw AuthException(metadata.invalidReason!!)
        val client = client(pid)
        if (active(client.ui) || active(client.login) || active(client.selection)) AuthTransport.fail("CLIENT_LOGIN_IN_PROGRESS")
        check(client)
        client.selected = null
        client.binding.setManaged(true)
        val job = job(AuthEventKindEnum.SELECTION, profile, pid)
        client.selection = job
        job.task = executor.submit {
            synchronized(this) {
                if (!active(job)) return@submit
                job.running = true
            }
            try {
                val session = load(profile)
                synchronized(this) {
                    check(client)
                    if (client.selection === job && job.state.status != OperationStatusEnum.CANCELLED) {
                        client.selected = profile to session
                        update(job, OperationStatusEnum.READY)
                    }
                }
            } catch (error: Exception) {
                update(job, OperationStatusEnum.FAILED, failure(error, AuthErrorCodeEnum.SESSION_IMPORT_FAILED))
            } finally {
                synchronized(this) {
                    job.running = false
                    if (client.selection === job) client.selection = null
                }
            }
        }
        return job.state
    }

    @Synchronized
    fun selected(pid: Int): SelectedProfile {
        val client = client(pid)
        return SelectedProfile(
            client.attached,
            if (active(client.selection)) ProfileSelectionStatusEnum.PREPARING else
                if (client.selected == null) ProfileSelectionStatusEnum.NOT_SELECTED else ProfileSelectionStatusEnum.READY,
            client.selected?.first
        )
    }

    /**
     * 驱动客户端登录或切换账号，等待关联的认证作业确认账号。
     */
    @Synchronized
    fun startClient(pid: Int, switchAccount: Boolean): AuthOperation {
        val client = client(pid)
        if (active(client.ui) || active(client.login) || active(client.selection)) AuthTransport.fail("CLIENT_LOGIN_IN_PROGRESS")
        if (!client.attached) AuthTransport.fail("CLIENT_NOT_ATTACHED")
        val selected = client.selected ?: AuthTransport.fail("PROFILE_NOT_READY")
        val target = selected.second.account ?: AuthTransport.fail("ACCOUNT_ID_REQUIRED")
        val job = job(
            AuthEventKindEnum.CLIENT_LOGIN, selected.first, pid,
            if (switchAccount) OperationStatusEnum.SWITCHING_ACCOUNT else OperationStatusEnum.LOGGING_IN_CLIENT
        )
        client.ui = job
        job.task = executor.submit {
            synchronized(this) {
                if (!active(job)) return@submit
                job.running = true
            }
            try {
                var attempt = 0
                var controlled = false
                var submitted = false
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (!active(job)) return@submit
                    attempt++
                    try {
                        val before = awaitAccount(pid) { check(client) }
                        check(client)
                        if (before.state == ClientAccountStateEnum.LOGGED_IN && before.accountId == target.accountId && before.region == target.region)
                            break
                        controlled = true
                        submitted = control(pid, before.state == ClientAccountStateEnum.LOGGED_IN)
                        if (!submitted && job.authentication == null) {
                            val after = awaitAccount(pid, allowLoginForm = false) { check(client) }
                            if (after.accountId != target.accountId || after.region != target.region)
                                AuthTransport.fail("CLIENT_WINDOW_NOT_READY")
                        }
                        break
                    } catch (error: Exception) {
                        val retryable =
                            error is UiAutomationException || (error is AuthException && error.code in setOf(
                                AuthErrorCodeEnum.CLIENT_CONTROL_DISABLED,
                                AuthErrorCodeEnum.CLIENT_CONTROL_NOT_FOUND,
                                AuthErrorCodeEnum.CLIENT_INVOKE_FAILED,
                                AuthErrorCodeEnum.CLIENT_UI_UNAVAILABLE,
                                AuthErrorCodeEnum.CLIENT_WINDOW_NOT_READY,
                            ))
                        if (!retryable || attempt >= 3) throw error
                        log.warn { "战网窗口操作失败（${error.message}），1秒后重试（${attempt + 1}/3）" }
                        Thread.sleep(1000)
                    }
                }
                if (submitted || job.authentication != null) awaitAuthentication(client, job)
                update(job, OperationStatusEnum.CLIENT_READY, skipped = !controlled)
            } catch (error: Exception) {
                update(job, OperationStatusEnum.FAILED, failure(error, AuthErrorCodeEnum.CLIENT_LOGIN_FAILED))
            } finally {
                synchronized(this) {
                    job.running = false
                    if (client.ui === job) client.ui = null
                }
            }
        }
        return job.state
    }

    private fun awaitAuthentication(client: Client, ui: Job) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(95)
        while (ui.authentication == null) {
            check(client)
            if (System.nanoTime() >= deadline) AuthTransport.fail("CLIENT_LOGIN_TIMEOUT")
            Thread.sleep(50)
        }
        val authentication = checkNotNull(ui.authentication)
        try {
            checkNotNull(authentication.task).get()
        } catch (_: CancellationException) {
            AuthTransport.fail("CLIENT_LOGIN_CANCELLED")
        }
        if (authentication.state.status != OperationStatusEnum.CLIENT_READY)
            throw AuthException(authentication.state.error ?: AuthError(AuthErrorCodeEnum.CLIENT_LOGIN_FAILED))
    }

    /**
     * 接收注入模块截获的登录 URL，按完整 URL 摘要拒绝重复使用，并立即返回异步作业 ID。
     * HTTP 认证失败会终止关联的界面作业并丢弃本次选用的会话。
     */
    @Synchronized
    internal fun submit(request: LoginRequest): LoginAccepted {
        val pid = request.process.pid
        val url = request.url.toString()
        val client = client(pid)
        if (!client.attached) AuthTransport.fail("CLIENT_NOT_ATTACHED")
        if (active(client.selection)) AuthTransport.fail("PROFILE_NOT_READY")
        val selected = client.selected ?: AuthTransport.fail("PROFILE_NOT_READY")
        if (active(client.login)) AuthTransport.fail("LOGIN_IN_PROGRESS")
        val ui = client.ui
        if (ui != null && (!active(ui) || ui.authentication != null)) AuthTransport.fail("CLIENT_LOGIN_IN_PROGRESS")
        if (clients.values.any { it !== client && active(it.login) && it.selected?.first?.let(::key) == key(selected.first) })
            AuthTransport.fail("LOGIN_IN_PROGRESS")
        val entry = request.url
        val fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(url.toByteArray()))
        if (!consumed.add(fingerprint)) AuthTransport.fail("LOGIN_URL_ALREADY_USED")
        val job = job(AuthEventKindEnum.LOGIN, selected.first, pid, OperationStatusEnum.AUTHENTICATING)
        client.login = job
        job.task = executor.submit {
            synchronized(this) {
                if (!active(job)) return@submit
                job.running = true
            }
            try {
                check(client)
                val callback = URI(AuthHttpFlow.parameters(entry).getValue("return"))
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", callback.port), 2000) }
                val startedAt = LocalDateTime.now(ZoneOffset.UTC)
                val candidate = authenticate(selected.second, url)
                update(job, OperationStatusEnum.CALLBACK_SUBMITTED)
                val target = candidate.account ?: AuthTransport.fail("ACCOUNT_ID_REQUIRED")
                val account = verifyLogin(pid, client.identity, startedAt)
                if (account.accountId != target.accountId || account.region != target.region)
                    AuthTransport.fail("ACCOUNT_MISMATCH")
                synchronized(this) {
                    if (clients[pid] !== client || client.login !== job || !active(job) ||
                        client.selected?.second !== selected.second
                    )
                        return@submit
                    store.save(selected.first, candidate)
                    client.selected = selected.first to candidate
                    update(job, OperationStatusEnum.CLIENT_READY)
                }
            } catch (error: Exception) {
                synchronized(this) {
                    if (clients[pid] === client && client.login === job && active(job) &&
                        client.selected?.second === selected.second && error is AuthException && error.code in setOf(
                            AuthErrorCodeEnum.SESSION_EXPIRED,
                            AuthErrorCodeEnum.ACCOUNT_MISMATCH
                        )
                    ) {
                        store.invalidate(selected.first)
                    }
                    update(job, OperationStatusEnum.FAILED, AuthError.fromAuthenticationFailure(error))
                }
            } finally {
                synchronized(this) {
                    if (clients[pid] === client && client.login === job && job.state.status == OperationStatusEnum.FAILED) {
                        if (ui != null && client.ui === ui) {
                            update(ui, OperationStatusEnum.FAILED, job.state.error)
                            ui.task?.cancel(true)
                        }
                        if (client.selected?.second === selected.second) client.selected = null
                    }
                    job.running = false
                    if (client.login === job) client.login = null
                }
            }
        }
        ui?.authentication = job
        return LoginAccepted(job.state.operationId)
    }

    @Synchronized
    fun cancelClientTasks(pid: Int) {
        val client = clients[pid] ?: return
        listOfNotNull(client.selection, client.login, client.ui).forEach { cancel(it.state.operationId) }
    }

    fun clientTasksRunning(pid: Int): Boolean = jobs.values.any { it.pid == pid && it.running }

    fun get(id: String): AuthOperation = jobs[id]?.state ?: AuthTransport.fail("OPERATION_NOT_FOUND")

    /**
     * 标记非终态作业为取消并请求线程中断；取消客户端登录时也取消其 HTTP 认证作业。
     * 取消采集时关闭本次浏览器并清理临时目录，保留账号配置。
     */
    @Synchronized
    fun cancel(id: String): AuthOperation {
        val job = jobs[id] ?: AuthTransport.fail("OPERATION_NOT_FOUND")
        if (active(job)) {
            update(job, OperationStatusEnum.CANCELLED)
            job.task?.cancel(true)
            if (job.kind == AuthEventKindEnum.NEW_LOGIN) browsers.close(job.state.operationId)
            job.pid?.let { pid ->
                clients[pid]?.let { client ->
                    if (job.kind == AuthEventKindEnum.CLIENT_LOGIN) job.authentication?.let { cancel(it.state.operationId) }
                    if (job.kind == AuthEventKindEnum.SELECTION) {
                        client.selected = null; client.selection = null
                    }
                }
            }
        }
        return job.state
    }

    @Synchronized
    fun clear(pid: Int): SelectedProfile {
        val client = client(pid)
        if (active(client.ui) || active(client.login)) AuthTransport.fail("CLIENT_LOGIN_IN_PROGRESS")
        client.selection?.let { cancel(it.state.operationId) }
        client.selected = null
        client.binding.setManaged(false)
        return selected(pid)
    }

    @Synchronized
    fun unbind(pid: Int) {
        val client = client(pid)
        listOfNotNull(client.selection, client.ui, client.login).forEach { cancel(it.state.operationId) }
        client.selected = null
        client.binding.close()
        clients.remove(pid)
    }

    /**
     * 先停止接收新作业并取消现有任务，再等待执行器退出，最后清理浏览器、会话和管道。
     */
    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            clients.keys.toList().forEach { runCatching { unbind(it) } }
            jobs.values.filter { active(it) }.forEach { cancel(it.state.operationId) }
        }
        executor.shutdownNow()
        executor.awaitTermination(15, TimeUnit.SECONDS)
        try {
            browsers.close()
        } finally {
            server?.close(); server = null
        }
    }
}
