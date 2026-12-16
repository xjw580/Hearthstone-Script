package club.xiaojiawei.hs.sdk.config.compose

import androidx.compose.runtime.Composable

/**
 * 插件管理的配置编辑、校验和保存页面。
 * @author 肖嘉威
 * @date 2026/11/26 12:44
 */
interface PluginConfigPage : AutoCloseable {
    /**
     * 在宿主导航容器内绘制页面。重组会重复调用此函数，页面实例由宿主保留。
     */
    @Composable
    fun Content()

    /**
     * 页面退出后在主线程释放页面资源。
     */
    override fun close() {}
}
