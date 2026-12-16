package club.xiaojiawei.hs.sdk.config

import club.xiaojiawei.hs.sdk.ConfigView
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

/**
 * 验证插件编辑副本、异步保存与配置快照隔离
 * @author 肖嘉威
 * @date 2026/12/16 00:13
 */
class PluginConfigTest {
    @Test
    fun pendingSaveUsesOriginalSnapshotAndRejectsOverlappingWrites() {
        val writes = mutableListOf<Map<String, String>>()
        val pending = CompletableFuture<Unit>()
        val values = mutableMapOf("mode" to "初始")
        val config = PluginConfig(values) {
            writes += it
            pending
        }
        values.clear()
        assertEquals("初始", config["mode"])
        config.put("mode", "第一份")
        val first = config.save().toCompletableFuture()
        config.put("mode", "第二份")
        val conflict = assertThrows(CompletionException::class.java) { config.save().toCompletableFuture().join() }
        assertInstanceOf(IllegalStateException::class.java, conflict.cause)
        assertEquals(listOf(mapOf("mode" to "第一份")), writes)
        assertFalse(first.isDone)
        pending.complete(Unit)
        assertTrue(first.isDone)
        config.save().toCompletableFuture().join()
        assertEquals(mapOf("mode" to "第二份"), writes.last())
        config.remove("mode")
        assertTrue(config.snapshot().isEmpty())
        assertEquals(2, writes.size)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun failedWriteReleasesSaveLockAndPreservesEdits(synchronous: Boolean) {
        var calls = 0
        val failure = IOException("写入失败")
        val config = PluginConfig(emptyMap()) {
            if (++calls == 1) {
                if (synchronous) throw failure
                CompletableFuture.failedFuture(failure)
            } else CompletableFuture.completedFuture(Unit)
        }
        config.put("key", "value")
        val error = assertThrows(CompletionException::class.java) { config.save().toCompletableFuture().join() }
        assertSame(failure, error.cause)
        assertEquals("value", config["key"])
        config.save().toCompletableFuture().join()
        assertEquals(2, calls)
    }

    @Test
    fun fixedViewAndCommittedContextAreIndependentOfMutableSource() {
        val values = mutableMapOf("key" to "值")
        val view = ConfigView.fixed(values)
        val snapshot = ConfigSnapshot(3, values)
        values["key"] = "changed"
        assertEquals("值", view["key"])
        assertEquals(view.snapshot(), snapshot.pluginContext().configSnapshot())
        assertEquals(3L, snapshot.revision)
    }
}
