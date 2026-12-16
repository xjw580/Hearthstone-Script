package club.xiaojiawei.hs.app.auth

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.JsonMappingException
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.treeToValue
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.security.SecureRandom
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 战网注入模块的命名管道服务端
 * @author 肖嘉威
 * @date 2026/11/8 23:37
 */
internal class AuthPipeServer(
    private val routeRoot: Path = Path.of(System.getProperty("java.io.tmpdir"), "HsBattleNetAuth"),
) : AuthIpc {
    private interface PipeIo : StdCallLibrary {
        fun ReadFile(
            handle: HANDLE,
            buffer: Pointer,
            size: Int,
            count: IntByReference,
            overlapped: WinBase.OVERLAPPED
        ): Boolean

        fun WriteFile(
            handle: HANDLE,
            buffer: Pointer,
            size: Int,
            count: IntByReference,
            overlapped: WinBase.OVERLAPPED
        ): Boolean

        fun GetOverlappedResult(
            handle: HANDLE,
            overlapped: WinBase.OVERLAPPED,
            count: IntByReference,
            wait: Boolean
        ): Boolean

        fun CancelIoEx(handle: HANDLE, overlapped: WinBase.OVERLAPPED): Boolean
    }

    val pipe = "\\\\.\\pipe\\hs-bnet-" + UUID.randomUUID().toString().replace("-", "")
    val token = HexFormat.of().formatHex(ByteArray(32).also { SecureRandom().nextBytes(it) })
    private val kernel = Kernel32.INSTANCE
    private val io = Native.load("kernel32", PipeIo::class.java, W32APIOptions.DEFAULT_OPTIONS)
    private val active = AtomicBoolean(true)
    private val workers = ConcurrentHashMap.newKeySet<Thread>()
    private val acceptThread: Thread
    private val listening = CountDownLatch(1)
    private val security = AuthPipeSecurity()
    private val bindings = ConcurrentHashMap<Int, Binding>()

    private inner class Binding(val process: ClientProcess, val onLogin: (LoginRequest) -> LoginAccepted) :
        AuthIpcBinding {
        val id = UUID.randomUUID().toString()
        val initialized = CompletableFuture<NativeInitialization>()

        override fun awaitInitialized(timeout: Duration): NativeInitialization = try {
            initialized.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            NativeInitialization.TimedOut
        }

        override fun setManaged(enabled: Boolean) {
            if (!active.get() || bindings[process.pid] !== this) AuthTransport.fail("IPC_DISCONNECTED")
            Files.createDirectories(routeRoot)
            val content = listOf(
                "[auth]", "Version=${AuthProtocol.VERSION}", "Managed=" + if (enabled) "1" else "0",
                "ServicePid=" + ProcessHandle.current().pid(), "Pipe=" + pipe, "Token=" + token,
                "BindingId=" + id, "Identity=" + process.identity
            ).joinToString("\r\n", postfix = "\r\n")
            val temporary = Files.createTempFile(routeRoot, "route-", ".tmp")
            try {
                Files.writeString(temporary, "\uFEFF" + content, Charsets.UTF_16LE)
                Files.move(temporary, routeRoot.resolve(process.pid.toString() + ".ini"), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }

        override fun close() {
            if (bindings[process.pid] !== this) return
            setManaged(false)
            bindings.remove(process.pid, this)
            initialized.completeExceptionally(AuthException(AuthErrorCodeEnum.IPC_DISCONNECTED))
        }
    }

    override fun bind(process: ClientProcess, onLogin: (LoginRequest) -> LoginAccepted): AuthIpcBinding {
        if (!active.get()) AuthTransport.fail("SERVICE_CLOSED")
        val binding = Binding(process, onLogin)
        if (bindings.putIfAbsent(process.pid, binding) != null) AuthTransport.fail("CLIENT_ALREADY_BOUND")
        try {
            binding.setManaged(false)
        } catch (error: Exception) {
            bindings.remove(process.pid, binding); throw error
        }
        return binding
    }

    private fun dispatch(method: String, params: JsonNode?): NativeAccepted {
        if (params == null || params.isNull) AuthTransport.fail("INVALID_PROCESS")
        val reference = try {
            AuthProtocol.mapper.treeToValue<NativeBindingReference>(params)
        } catch (error: JsonMappingException) {
            AuthTransport.fail(if (error.path.firstOrNull()?.fieldName == "bindingId") "STALE_BINDING" else "INVALID_PROCESS")
        }
        val pid = reference.battleNetPid?.takeIf { it > 0 } ?: AuthTransport.fail("INVALID_PROCESS")
        val binding = bindings[pid] ?: AuthTransport.fail("CLIENT_NOT_BOUND")
        if (reference.bindingId != binding.id)
            AuthTransport.fail("STALE_BINDING")
        return when (method) {
            "client.initialized" -> {
                val report = try {
                    AuthProtocol.mapper.treeToValue<NativeInitializationParams>(params)
                } catch (_: JsonMappingException) {
                    AuthTransport.fail("INVALID_INITIALIZATION_RESULT")
                }
                val success = report.success ?: AuthTransport.fail("INVALID_INITIALIZATION_RESULT")
                val result = if (success) NativeInitialization.Ready else {
                    val stage = report.stage ?: AuthTransport.fail("INVALID_INITIALIZATION_RESULT")
                    val code = report.code ?: AuthTransport.fail("INVALID_INITIALIZATION_RESULT")
                    NativeInitialization.Failed(stage, code)
                }
                binding.initialized.complete(result)
                NativeAccepted()
            }

            "login.submit" -> {
                val request = try {
                    AuthProtocol.mapper.treeToValue<NativeLoginParams>(params)
                } catch (_: JsonMappingException) {
                    AuthTransport.fail("INVALID_LOGIN_URL")
                }
                val loginUrl = request.loginUrl ?: AuthTransport.fail("INVALID_LOGIN_URL")
                val accepted =
                    binding.onLogin(LoginRequest(binding.process, AuthHttpFlow.entry(loginUrl)))
                NativeAccepted(operationId = accepted.operationId)
            }

            else -> AuthTransport.fail("METHOD_NOT_ALLOWED")
        }
    }

    init {
        val first = try {
            create()
        } catch (error: Exception) {
            security.close(); throw error
        }
        acceptThread = Thread.ofPlatform().daemon().name("BattleNetAuth pipe").start {
            var handle = first
            try {
                while (active.get()) {
                    val connected = perform(handle, IntByReference(), 0) { overlapped, _ ->
                        val ok = kernel.ConnectNamedPipe(handle, overlapped)
                        val error = if (ok) 0 else kernel.GetLastError()
                        listening.countDown()
                        when {
                            ok || error == 535 -> 1; error == 997 -> 0; else -> -1
                        }
                    }
                    if (!active.get()) break
                    if (connected) {
                        val client = handle
                        handle = create()
                        val worker = Thread.ofPlatform().daemon().name("BattleNetAuth request").unstarted {
                            try {
                                serve(client)
                            } finally {
                                release(client); workers.remove(Thread.currentThread())
                            }
                        }
                        workers.add(worker)
                        worker.start()
                    } else {
                        release(handle); handle = create()
                    }
                }
            } finally {
                release(handle)
            }
        }
        try {
            if (!listening.await(5, TimeUnit.SECONDS)) AuthTransport.fail("PIPE_START_TIMEOUT")
            if (!kernel.WaitNamedPipe(pipe, 5000)) AuthTransport.fail("PIPE_START_TIMEOUT")
        } catch (error: Exception) {
            close(); throw error
        }
    }

    private fun create(): HANDLE {
        val handle = kernel.CreateNamedPipe(pipe, 3 or 0x40000000, 8, 255, 65536, 65536, 0, security.attributes)
        if (handle == WinBase.INVALID_HANDLE_VALUE) AuthTransport.fail("PIPE_CREATE_FAILED")
        return handle
    }

    private fun release(handle: HANDLE) {
        kernel.DisconnectNamedPipe(handle); kernel.CloseHandle(handle)
    }

    /**
     * 执行一次重叠 I/O：start 返回 1 表示同步完成，0 表示待完成，-1 表示失败。
     * 超时或停止服务时先取消并等待内核结束操作，再释放事件，避免异步访问已释放的资源。
     */
    private fun perform(
        handle: HANDLE, count: IntByReference, timeout: Long,
        start: (WinBase.OVERLAPPED, IntByReference) -> Int
    ): Boolean {
        val event = kernel.CreateEvent(null, true, false, null)
        val overlapped = WinBase.OVERLAPPED().also {
            it.hEvent = event
            // 内核异步更新 OVERLAPPED 内存，后续 JNA 调用不能用 Java 字段覆盖它。
            it.setAutoSynch(false)
            it.write()
        }
        var pending = false
        try {
            when (start(overlapped, count)) {
                1 -> return true; -1 -> return false
            }
            pending = true
            val deadline =
                if (timeout == 0L) Long.MAX_VALUE else System.nanoTime() + TimeUnit.SECONDS.toNanos(
                    timeout
                )
            while (active.get() && System.nanoTime() < deadline) {
                when (kernel.WaitForSingleObject(event, 100)) {
                    0 -> {
                        pending = false; return io.GetOverlappedResult(handle, overlapped, count, false)
                    }

                    258 -> Unit
                    else -> return false
                }
            }
            return false
        } finally {
            if (pending) {
                io.CancelIoEx(handle, overlapped)
                io.GetOverlappedResult(handle, overlapped, count, true)
            }
            kernel.CloseHandle(event)
        }
    }

    /**
     * 每个连接由独立工作线程处理一条以换行结束的 JSON 请求，帧最大为 256 KiB。
     * 收到完整帧后回复并结束连接，不复用连接处理后续请求。
     */
    private fun serve(handle: HANDLE) {
        try {
            val bytes = ByteArrayOutputStream()
            val count = IntByReference()
            Memory(4096).use { buffer ->
                while (active.get()) {
                    if (!perform(handle, count, 20) { overlap, n ->
                            if (io.ReadFile(
                                    handle,
                                    buffer,
                                    4096,
                                    n,
                                    overlap
                                )
                            ) 1 else if (kernel.GetLastError() == 997) 0 else -1
                        } || count.value == 0) return
                    for (byte in buffer.getByteArray(0, count.value)) {
                        if (byte == 10.toByte()) {
                            respond(handle, bytes.toByteArray())
                            return
                        }
                        bytes.write(byte.toInt())
                        if (bytes.size() > 256 * 1024) return
                    }
                }
            }
        } catch (_: Exception) {
            // 当前连接的非法请求或断连不影响其他客户端。
        }
    }

    /**
     * 校验协议版本、请求 ID 和实例令牌后分发；响应沿用请求 ID，并以换行封帧。
     * 分段写出完成后短暂等待对端断开，再由工作线程释放管道句柄。
     */
    private fun respond(handle: HANDLE, frame: ByteArray) {
        val request = AuthProtocol.mapper.readValue<NativeRequest<JsonNode>>(frame) ?: return
        if (request.version != AuthProtocol.VERSION || request.id.isEmpty() || request.id.length > 100 || request.token != token) return
        val response = try {
            NativeResponse(request.id, ok = true, result = dispatch(request.method, request.params))
        } catch (error: Exception) {
            NativeResponse(
                request.id, ok = false,
                error = NativeError((error as? AuthException)?.error?.rawCode ?: "INTERNAL_ERROR")
            )
        }
        val data = AuthProtocol.mapper.writeValueAsBytes(response) + byteArrayOf(10)
        Memory(data.size.toLong()).use { buffer ->
            buffer.write(0, data, 0, data.size)
            val count = IntByReference()
            var offset = 0
            while (offset < data.size) {
                if (!perform(handle, count, 5) { overlap, n ->
                        if (io.WriteFile(handle, buffer.share(offset.toLong()), data.size - offset, n, overlap)) 1
                        else if (kernel.GetLastError() == 997) 0 else -1
                    } || count.value == 0) return
                offset += count.value
            }
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (active.get() && System.nanoTime() < deadline) {
            if (!kernel.PeekNamedPipe(handle, null, 0, null, IntByReference(), null)) return
            Thread.sleep(10)
        }
    }

    override fun close() {
        try {
            bindings.values.toList().forEach { it.close() }
        } finally {
            active.set(false)
            try {
                acceptThread.join(2000)
                workers.toList().forEach { it.join(2000) }
            } finally {
                security.close()
            }
        }
    }
}
