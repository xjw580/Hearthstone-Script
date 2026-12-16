package club.xiaojiawei.hs.app.auth

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.utils.UiAutomationException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

internal val CLIENT_IDENTITY_TIMEOUT: Duration = Duration.ofSeconds(10)

/**
 * 战网窗口操作与进程绑定的账号身份读取
 * @author 肖嘉威
 * @date 2026/11/8 23:41
 */
internal class AuthClientRuntime(
    private val logs: Path = Path.of(System.getenv("LOCALAPPDATA"), "Battle.net", "Logs")
) {
    /**
     * 读取进程创建时间标识，供绑定后的调用识别 PID 被其他进程复用的情况。
     */
    fun identity(pid: Int): String {
        return AuthProcesses.identity(pid)
    }

    fun control(pid: Int, switchAccount: Boolean) = AuthClientController.control(pid, switchAccount)

    /**
     * 结合窗口状态和对应启动时间的日志确认账号。
     * 只有两次读取的登录记录一致、进程未更换且地区为 CN 时才返回账号 ID。
     */
    fun current(pid: Int, timeout: Duration): ClientAccount {
        val before = identity(pid)
        val first = loginRecord(createdAt(before))
        return readAccount(pid, before, first, timeout, includeBattleTag = true)
    }

    fun verifyLogin(pid: Int, process: String, startedAt: LocalDateTime): ClientAccount {
        val deadline = System.nanoTime() + CLIENT_IDENTITY_TIMEOUT.toNanos()
        val start = createdAt(process)
        var attempts = 0
        var nextRead = 0L
        var reason = "未找到本次战网登录记录"
        while (System.nanoTime() < deadline) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (process != identity(pid)) AuthTransport.fail("CLIENT_PROCESS_CHANGED")
            val record = loginRecord(start)?.takeIf {
                !LocalDateTime.parse(it.second.replace(' ', 'T')).isBefore(startedAt)
            }
            val now = System.nanoTime()
            if (record != null && attempts < 3 && (attempts == 0 || now >= nextRead) && now < deadline) {
                val account =
                    readAccount(pid, process, record, Duration.ofNanos(deadline - now), includeBattleTag = false)
                if (account.state == ClientAccountStateEnum.LOGGED_IN && account.accountId != null && System.nanoTime() < deadline)
                    return account
                if (account.state == ClientAccountStateEnum.NOT_READY || account.state == ClientAccountStateEnum.LOGIN) {
                    reason = "战网客户端尚未完成登录"
                } else {
                    reason = if (account.region == null) "无法读取战网账号地区" else "战网登录记录发生变化"
                    attempts++
                    nextRead = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
                }
            }
            val remaining = deadline - System.nanoTime()
            if (remaining > 0) TimeUnit.NANOSECONDS.sleep(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(250)))
        }
        log.warn { "战网账号核对超时：$reason" }
        AuthTransport.fail("CLIENT_IDENTITY_TIMEOUT")
    }

    private fun readAccount(
        pid: Int,
        process: String,
        first: Pair<String, String>?,
        timeout: Duration,
        includeBattleTag: Boolean,
    ): ClientAccount {
        val ui = try {
            AuthClientController.identity(pid, timeout, includeBattleTag)
        } catch (error: AuthException) {
            if (error.error.rawCode == "CLIENT_PROCESS_CHANGED" || error.code == AuthErrorCodeEnum.CLIENT_NOT_RUNNING) throw error
            return ClientAccount(ClientAccountStateEnum.UNKNOWN)
        } catch (_: UiAutomationException) {
            return ClientAccount(ClientAccountStateEnum.UNKNOWN)
        }
        val state = ui.state
        if (state != ClientAccountStateEnum.LOGGED_IN) return ClientAccount(state)
        val last = loginRecord(createdAt(process))
        if (process != identity(pid)) AuthTransport.fail("CLIENT_PROCESS_CHANGED")
        val region = ui.region
        val id = if (first != null && first == last && region == "CN") last.first else null
        return ClientAccount(state, id, region, ui.battleTag)
    }

    private fun loginRecord(start: Long): Pair<String, String>? = runCatching { readLog(start) }.getOrNull()

    private fun readLog(start: Long): Pair<String, String>? {
        val candidates = Files.list(logs).use { paths ->
            paths.filter {
                val timestamp = logTime(it.fileName.toString())
                timestamp != null && timestamp - start in 0..10000
            }.toList()
        }
        if (candidates.size != 1) return null
        return parseLogin(Files.readString(candidates.single()))
    }

    companion object {
        /**
         * 将原生程序返回的 FILETIME 高低位转换为 Unix 毫秒，用于匹配本次进程的日志文件。
         */
        fun createdAt(identity: String): Long {
            val parts = identity.split(':')
            if (parts.size != 2) AuthTransport.fail("CLIENT_IDENTITY_UNAVAILABLE")
            return ((parts[0].toBigInteger().shiftLeft(32) + parts[1].toBigInteger() -
                    "116444736000000000".toBigInteger()) / 10000.toBigInteger()).toLong()
        }

        fun logTime(name: String): Long? {
            val match = Regex("""battle\.net-(\d{8}T\d{6}\.\d{6})\.log""").matchEntire(name) ?: return null
            return runCatching {
                LocalDateTime.parse(match.groupValues[1], DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSSSSS"))
                    .toInstant(ZoneOffset.UTC).toEpochMilli()
            }.getOrNull()
        }

        /**
         * 按日志顺序保留最近一次成功登录；遇到登出记录清空账号，返回值同时保留登录时间用于一致性比较。
         */
        fun parseLogin(text: String): Pair<String, String>? {
            var account: Pair<String, String>? = null
            for (line in text.lineSequence()) {
                if (!line.contains("[BNLogin]")) continue
                if (Regex("""\bLogout\b""").containsMatchIn(line)) {
                    account = null; continue
                }
                val stamp = Regex("""^\w (\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d+)""").find(line) ?: continue
                val match = Regex(
                    """Logged into Battle\.net successfully\. \|bnet=\d+:\d+:([0-9a-f]+)\|""",
                    RegexOption.IGNORE_CASE
                ).find(line) ?: continue
                val id = match.groupValues[1].toBigInteger(16)
                if (id.signum() > 0) account = id.toString() to stamp.groupValues[1]
            }
            return account
        }
    }
}
