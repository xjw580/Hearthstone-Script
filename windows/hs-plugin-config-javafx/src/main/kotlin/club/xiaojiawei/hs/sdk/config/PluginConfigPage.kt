package club.xiaojiawei.hs.sdk.config

import javafx.scene.Node

/**
 * 插件配置页面，页面自行处理编辑、校验和保存。
 * @author 肖嘉威
 * @date 2026/10/24
 */
interface PluginConfigPage : AutoCloseable {
    fun content(): Node
    override fun close() {}
}
