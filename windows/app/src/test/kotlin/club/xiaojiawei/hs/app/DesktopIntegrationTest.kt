package club.xiaojiawei.hs.app

import ch.qos.logback.classic.LoggerContext
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.interfaces.closer.Closable
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.statistics.DesktopStatistics
import club.xiaojiawei.hs.app.update.WindowsUpdateService
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.core.ObservedGameTracker.OutcomeEnum
import club.xiaojiawei.hs.host.statistics.StatisticsRecord
import club.xiaojiawei.hs.host.update.ReleaseUpdate
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import kotlin.test.*

/**
 * Windows 配置、统计、任务、更新及日志隔离测试
 * @author 肖嘉威
 * @date 2026/12/16 00:01
 */
class DesktopIntegrationTest {
    @TempDir
    lateinit var directory: Path

    private fun launch(mode: String) {
        val args = directory.resolve("classpath.txt").toFile()
        args.writeText("-cp \"" + System.getProperty("desktop.test.classpath").replace('\\', '/') + "\"")
        val output = directory.resolve("process.log").toFile()
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "@${args.absolutePath}",
            javaClass.name, mode
        ).directory(directory.toFile()).redirectErrorStream(true).redirectOutput(output).start()
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), mode)
            assertEquals(0, process.exitValue(), output.readText())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    @Test
    fun app01ReloadFromFreshJvmAndReleaseLogLock() {
        launch("save")
        launch("reload")
        val log = directory.resolve("log/hs_script.log")
        assertContains(Files.readString(log), "java.lang.IllegalStateException: APP-07")
        Files.delete(log)
    }

    @Test
    fun app02MalformedFieldsAndReadOnlyFile() {
        val config = directory.resolve("config/script.ini").toFile()
        config.parentFile.mkdirs()
        config.writeText("[strategy]\nACTION_CONFIRMATION_TIMEOUT=invalid\n[plugin]\nDISABLED_PLUGINS=[")
        launch("defaults")
        val original = config.readBytes()
        assertTrue(config.setReadOnly())
        try {
            launch("readOnly")
            assertContentEquals(original, config.readBytes())
        } finally {
            assertTrue(config.setWritable(true))
        }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val strategy = ConfigEnum.ENGINE_STRATEGY
            val timeout = ConfigEnum.ACTION_CONFIRMATION_TIMEOUT
            when (args.single()) {
                "save" -> {
                    assertEquals(strategy.defaultValue, strategy.getString())
                    strategy.putString("测试 策略", false)
                    timeout.putInt(17)
                    LoggerFactory.getLogger("APP").error("测试异常", IllegalStateException("APP-07"))
                    (LoggerFactory.getILoggerFactory() as LoggerContext).stop()
                }

                "reload" -> {
                    assertEquals("测试 策略", strategy.getString())
                    assertEquals(17, timeout.getInt())
                }

                "defaults" -> {
                    assertEquals(timeout.defaultValue.toInt(), timeout.getInt())
                    assertNull(ConfigEnum.DISABLED_PLUGINS.getArray(String::class.java))
                    assertEquals(strategy.defaultValue, strategy.getString())
                }

                "readOnly" -> assertFailsWith<IOException> { strategy.putString("不能写入") }
                else -> error("未知配置场景")
            }
        }
    }

    @Test
    fun app03CommittedRecordsSurviveReopenAndRespectHalfOpenInterval() {
        val path = directory.resolve("数据 统计.db")
        val store = DesktopStatistics.open(path)
        val record = StatisticsRecord("对局", null, OutcomeEnum.WON, Instant.EPOCH, Instant.ofEpochMilli(5), 5, 9)
        assertTrue(store.records(null, null).isEmpty())
        assertTrue(store.save(record))
        assertFalse(store.save(record.copy(experience = 20)))
        val reopened = DesktopStatistics.open(path)
        assertEquals(listOf(record), reopened.records(record.observedEnd, null))
        assertTrue(reopened.records(null, record.observedEnd).isEmpty())
        assertFailsWith<SQLException> { reopened.save(record.copy(id = "bad", observedDurationMs = -1)) }
        assertEquals(listOf(record), reopened.records(null, null))
        Files.delete(path)
    }

    @Test
    fun app03FailedMigrationRollsBackRenameAndCopy() {
        val path = directory.resolve("旧库.db")
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                it.execute("CREATE TABLE records(session_id,epoch,strategy_id,strategy_name,run_mode,outcome,observed_start,observed_end,observed_duration_ms,experience)")
                it.execute("INSERT INTO records VALUES(1,1,null,null,null,'WON',0,1,1,1),(2,2,null,null,null,'BAD',0,1,1,1)")
            }
        }
        assertFailsWith<SQLException> { DesktopStatistics.open(path) }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                assertEquals(1, it.executeUpdate("UPDATE records SET outcome='LOST' WHERE session_id=2"))
            }
        }
        assertEquals(listOf("legacy:2:2", "legacy:1:1"), DesktopStatistics.open(path).records(null, null).map { it.id })
        Files.delete(path)
    }

    @Test
    fun app05PageAndRunCancellationInvalidateQueuedFailures() {
        val dispatched = ArrayDeque<() -> Unit>()
        val failures = mutableListOf<Throwable>()
        var running = true
        var page = true
        val task = AutomationTask({ running }, { failures.add(it) }, { dispatched.add(it) })
        val current = task.forPage { page }
        current.run { throw CancellationException() }
        assertTrue(dispatched.isEmpty())
        current.run { error("过期") }
        page = false
        dispatched.removeFirst()()
        current.run { fail("页面已退出") }
        page = true
        current.run { error("有效") }
        dispatched.removeFirst()()
        task.run { error("停止") }
        running = false
        dispatched.removeFirst()()
        task.run { fail("任务已停止") }
        assertEquals(listOf("有效"), failures.map { it.message })
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun app05TaskRemovalDuringStopDoesNotSkipOtherTasks() {
        val stopped = mutableListOf<Int>()
        val tasks = List(2) { id ->
            object : Closable {
                override fun stopAll() {
                    stopped += id
                    TaskManager.removeTask(this)
                    if (id == 0) error("APP-05")
                }
            }
        }
        try {
            repeat(2) { tasks.forEach(TaskManager::addTask) }
            repeat(2) { TaskManager.closeAllTasks() }
            assertEquals(listOf(0, 1), stopped.sorted())
        } finally {
            tasks.forEach(TaskManager::removeTask)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["truncated", "text", "range", "empty", "http", "complete"])
    fun app06DownloadOnlyReplacesTargetAfterCompleteTransfer(mode: String) {
        val service = WindowsUpdateService { url ->
            (URI(url).toURL().openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val file = directory.resolve("安装.zip").toFile().apply { writeText("原文件") }
        val payload = "data".toByteArray()
        server.createContext("/") { exchange ->
            exchange.use {
                it.responseHeaders.add("Content-Type", if (mode == "text") "text/html" else "application/zip")
                val resumed = it.requestHeaders.getFirst("Range") == "bytes=2-"
                if (mode == "truncated") {
                    it.responseHeaders.add("Content-Range", if (resumed) "bytes 2-3/4" else "bytes 0-1/4")
                }
                val status = when (mode) {
                    "range", "truncated" -> 206
                    "http" -> 503
                    else -> 200
                }
                val size = if (mode == "truncated") 2 else 4
                it.sendResponseHeaders(status, if (mode == "empty") -1 else size.toLong())
                if (mode != "empty") it.responseBody.write(payload, if (resumed) 2 else 0, size)
            }
        }
        server.start()
        try {
            val update = ReleaseUpdate("", "", file.name, "http://127.0.0.1:${server.address.port}/", "")
            val transfer = { service.download(update, file) { _, _ -> } }
            if (mode == "complete") {
                transfer()
                assertContentEquals(payload, file.readBytes())
                assertEquals(listOf(file.name), directory.toFile().list()!!.toList())
            } else {
                val failure = assertFailsWith<IOException> { transfer() }
                assertTrue(service.errorMessage(failure).isNotBlank())
                assertEquals("原文件", file.readText())
                if (mode == "truncated") {
                    assertEquals("da", File("$file.part").readText())
                    transfer()
                    assertContentEquals(payload, file.readBytes())
                    assertEquals(listOf(file.name), directory.toFile().list()!!.toList())
                }
            }
        } finally {
            server.stop(0)
        }
    }
}
