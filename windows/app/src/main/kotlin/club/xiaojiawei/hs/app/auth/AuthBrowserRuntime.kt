package club.xiaojiawei.hs.app.auth

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap

/**
 * 浏览器采集作业及临时用户目录管理
 * @author 肖嘉威
 * @date 2026/11/8 23:30
 */
internal class AuthBrowserRuntime : Closeable {
    data class Browser(val type: BrowserTypeEnum, val pid: Long, val port: Int, val directory: Path) {
        val endpoint get() = "http://127.0.0.1:" + port
    }

    private val running = ConcurrentHashMap<String, Browser>()

    fun validate(options: BrowserOptions) {
        BattleNetProfiles.validate(options.profileRoot)
        if (options.browserPath.any { it == '\r' || it == '\n' || it == '"' } ||
            !runCatching { Path.of(options.browserPath).isAbsolute }.getOrDefault(false))
            AuthTransport.fail("INVALID_BROWSERPATH")
        if (!Files.isRegularFile(Path.of(options.browserPath))) AuthTransport.fail("BROWSER_NOT_FOUND")
    }

    fun get(operationId: String): Browser = running[operationId] ?: AuthTransport.fail("BROWSER_NOT_RUNNING")

    private fun reachable(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
    }.isSuccess

    fun open(operationId: String, ref: BrowserOptions, visible: Boolean = true): Browser {
        validate(ref)
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val directory = Files.createTempDirectory("hs-bn-auth-")
        val firefox = ref.browser == BrowserTypeEnum.FIREFOX
        val arguments = if (firefox) mutableListOf(
            "--no-remote",
            "--profile",
            directory.toString(),
            "--remote-debugging-port",
            port.toString()
        )
        else mutableListOf(
            "--remote-debugging-address=127.0.0.1", "--remote-debugging-port=" + port,
            "--user-data-dir=" + directory, "--no-first-run", "--no-default-browser-check", "--disable-background-mode"
        )
        if (!visible) arguments.add(if (firefox) "--headless" else "--headless=new")
        arguments.add(if (visible) "https://account.battlenet.com.cn/overview" else "about:blank")
        try {
            val child = ProcessBuilder(listOf(ref.browserPath) + arguments)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            running[operationId] = Browser(ref.browser, child.pid(), port, directory)
            repeat(100) {
                if (reachable(port)) {
                    val actual = AuthProcesses.browser(ref.browserPath, directory)
                    if (actual?.port == port) {
                        val browser = Browser(ref.browser, actual.pid, port, directory)
                        running[operationId] = browser
                        return browser
                    }
                }
                Thread.sleep(100)
            }
            AuthTransport.fail("BROWSER_START_TIMEOUT")
        } catch (error: Exception) {
            if (running.containsKey(operationId)) close(operationId)
            else runCatching { Files.deleteIfExists(directory) }
            throw error
        }
    }

    /**
     * 关闭本次采集的浏览器，确认退出后尝试删除临时目录。
     * 目录删除失败不改变已经保存的采集结果。
     */
    fun close(operationId: String) {
        val entry = running[operationId] ?: return
        val handle = ProcessHandle.of(entry.pid).orElse(null)
        if (handle?.isAlive == true || reachable(entry.port)) {
            runCatching {
                if (entry.type == BrowserTypeEnum.FIREFOX) {
                    AuthBrowserConnection(entry.endpoint.replace("http:", "ws:") + "/session", entry.endpoint).use {
                        it.call(
                            "session.new",
                            mapOf("capabilities" to mapOf("alwaysMatch" to mapOf("browserName" to "firefox")))
                        )
                        it.call("browser.close")
                    }
                } else {
                    val version = AuthTransport.json(entry.endpoint + "/json/version")
                    AuthBrowserConnection(
                        version.path("webSocketDebuggerUrl").asText(),
                        entry.endpoint
                    ).use { it.call("Browser.close") }
                }
            }
            val deadline = System.nanoTime() + 2_000_000_000
            while (System.nanoTime() < deadline && (handle?.isAlive == true || reachable(entry.port))) Thread.sleep(50)
            if (handle?.isAlive == true) {
                handle.descendants().use { it.forEach { child -> child.destroyForcibly() } }
                handle.destroyForcibly()
            }
            val forcedDeadline = System.nanoTime() + 2_000_000_000
            while (System.nanoTime() < forcedDeadline && (handle?.isAlive == true || reachable(entry.port))) Thread.sleep(
                50
            )
            if (handle?.isAlive == true || reachable(entry.port)) AuthTransport.fail("BROWSER_STOP_FAILED")
        }
        running.remove(operationId)
        runCatching {
            Files.walkFileTree(entry.directory, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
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
    }

    override fun close() {
        var failure: Exception? = null
        running.keys.toList().forEach { id ->
            try {
                close(id)
            } catch (error: Exception) {
                failure = error
            }
        }
        failure?.let { throw it }
    }
}
