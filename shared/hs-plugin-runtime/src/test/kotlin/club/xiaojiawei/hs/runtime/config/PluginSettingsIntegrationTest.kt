package club.xiaojiawei.hs.runtime.config

import club.xiaojiawei.hs.sdk.ConfigView
import club.xiaojiawei.hs.sdk.StrategyPlugin
import club.xiaojiawei.hs.sdk.plugin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor

/**
 * 验证插件设置持久化失败恢复和关闭时机
 * @author 肖嘉威
 * @date 2026/12/16 00:17
 */
class PluginSettingsIntegrationTest {
    @TempDir
    lateinit var directory: Path
    private val file get() = directory.resolve("插件 设置").resolve("config.properties")
    private val direct = Executor { it.run() }

    @Test
    fun firstLoadIsReadOnlyAndSubmittedValuesAreCopied() {
        val jobs = ArrayDeque<Runnable>()
        val store = PluginConfigurationStore(file, jobs::addLast)
        val first = store.load().toCompletableFuture()
        assertNull(store.snapshot())
        jobs.removeFirst().run()
        assertTrue(first.join().values.isEmpty())
        assertFalse(Files.exists(file.parent))
        val submitted = mutableMapOf("设置" to "空 格\n下一行", "空" to "")
        val copy = submitted.toMap()
        val saved = store.save(submitted).toCompletableFuture()
        submitted.clear()
        jobs.removeFirst().run()
        assertEquals(copy, saved.join().values)
        assertEquals(copy, PluginConfigurationStore(file, direct).load().toCompletableFuture().join().values)
    }

    @Test
    fun failedAtomicReplacementPreservesOriginalAndRemovesStagingFile() {
        val first = PluginConfigurationStore(file, direct).save(mapOf("k" to "旧值")).toCompletableFuture().join()
        val original = Files.readAllBytes(file)
        val failure = IOException("替换失败")
        val store = PluginConfigurationStore(file, direct) { temporary, destination ->
            assertTrue(Files.isRegularFile(temporary))
            assertTrue(Files.isSameFile(file, destination))
            throw failure
        }
        assertEquals(first, store.load().toCompletableFuture().join())
        val failed = assertThrows(CompletionException::class.java) {
            store.save(mapOf("k" to "新值")).toCompletableFuture().join()
        }
        assertSame(failure, failed.cause)
        assertEquals(first, store.snapshot())
        assertArrayEquals(original, Files.readAllBytes(file))
        assertEquals(listOf(file), Files.list(file.parent).use { it.toList() })
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "missing=metadata", "malformed-utf8"])
    fun corruptFileIsNeverOverwritten(text: String) {
        Files.createDirectories(file.parent)
        val data = if (text == "malformed-utf8") byteArrayOf(0xC2.toByte()) else text.toByteArray()
        Files.write(file, data)
        val store = PluginConfigurationStore(file, direct)
        val error = assertThrows(CompletionException::class.java) { store.load().toCompletableFuture().join() }
        assertInstanceOf(IOException::class.java, error.cause)
        assertThrows(CompletionException::class.java) { store.save(emptyMap()).toCompletableFuture().join() }
        assertNull(store.snapshot())
        assertArrayEquals(data, Files.readAllBytes(file))
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun releasesPluginOnlyAfterPendingSaveAndNotification(failNotification: Boolean) {
        val jobs = ArrayDeque<Runnable>()
        val store = PluginConfigurationStore(file, jobs::addLast)
        val loaded = store.load().toCompletableFuture()
        jobs.removeFirst().run()
        loaded.join()
        val events = mutableListOf<String>()
        val lease = PluginSettingsLease { events += "release" }
        val editor = lease.editor(store, "sample", object : StrategyPlugin {
            override fun definition() = plugin("sample", "示例", "1") {}

            override fun onConfigChanged(config: ConfigView) {
                events += config["name"].orEmpty()
                check(!failNotification)
            }
        })
        editor.put("name", "已保存")
        val saved = editor.save().toCompletableFuture()
        lease.close { events += "close" }
        lease.close { events += "duplicate" }
        assertEquals(listOf("close"), events)
        jobs.removeFirst().run()
        saved.join()
        assertEquals(listOf("close", "已保存", "release"), events)
        assertEquals("已保存", store.view["name"])
        assertThrows(CompletionException::class.java) { editor.save().toCompletableFuture().join() }
        assertTrue(jobs.isEmpty())
    }

    @Test
    fun closingPageFailureStillReleasesExactlyOnce() {
        var count = 0
        val lease = PluginSettingsLease { count++ }
        assertThrows(IllegalStateException::class.java) { lease.close { error("关闭失败") } }
        lease.close()
        assertEquals(1, count)
    }
}
