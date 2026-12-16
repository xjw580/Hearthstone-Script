package club.xiaojiawei.hs.sdk.config

import club.xiaojiawei.hs.sdk.ConfigView
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/**
 * 插件页面的配置编辑副本。
 * @author 肖嘉威
 * @date 2026/11/5 15:39
 */
class PluginConfig(
    initial: Map<String, String>,
    private val persist: (Map<String, String>) -> CompletionStage<Unit>,
) : ConfigView {
    private val values = initial.toMutableMap()
    private var saving = false

    @Synchronized
    override fun snapshot(): Map<String, String> = java.util.Map.copyOf(values)

    @Synchronized
    override fun get(key: String): String? = values[key]

    /**
     * 在编辑副本中设置配置值；调用 save 后才会持久化。
     */
    @Synchronized
    fun put(key: String, value: String) {
        values[key] = value
    }

    /**
     * 从编辑副本中移除配置项；调用 save 后才会持久化。
     */
    @Synchronized
    fun remove(key: String) {
        values.remove(key)
    }

    /**
     * 保存调用时的编辑值，成功后策略可读取这些值。
     */
    @Synchronized
    fun save(): CompletionStage<Unit> {
        if (saving) return CompletableFuture.failedFuture(IllegalStateException("配置正在保存"))
        saving = true
        return try {
            persist(snapshot()).whenComplete { _, _ -> synchronized(this) { saving = false } }
        } catch (failure: Exception) {
            saving = false
            CompletableFuture.failedFuture(failure)
        }
    }
}
