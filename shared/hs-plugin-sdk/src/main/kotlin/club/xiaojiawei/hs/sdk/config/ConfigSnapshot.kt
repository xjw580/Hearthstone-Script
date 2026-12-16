package club.xiaojiawei.hs.sdk.config

import club.xiaojiawei.hs.sdk.PluginContext

/**
 * 已提交的配置快照，变更后版本必须递增。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ConfigSnapshot(
    /**
     * 配置快照的非负修订号。
     */
    val revision: Long,
    values: Map<String, String>
) {
    /**
     * 已提交配置的不可变键值快照。
     */
    val values: Map<String, String> = PluginContext(values).configSnapshot()

    init { require(revision >= 0) { "revision must be non-negative" } }

    /**
     * 获取配置快照的修订号。
     */
    fun revision() = revision
    /**
     * 获取已提交配置的不可变键值快照。
     */
    fun values() = values
    /**
     * 使用该快照创建配置固定的插件上下文。
     */
    fun pluginContext() = PluginContext(values)
    override fun equals(other: Any?) = other is ConfigSnapshot && revision == other.revision && values == other.values
    override fun hashCode() = 31 * revision.hashCode() + values.hashCode()
    override fun toString() = "ConfigSnapshot[revision=$revision, values=$values]"
}
