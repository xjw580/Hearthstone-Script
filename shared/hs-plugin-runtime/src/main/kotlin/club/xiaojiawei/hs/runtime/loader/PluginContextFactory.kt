/**
 * @author 肖嘉威
 * @date 2026/10/24
 */
package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.PluginContext
import club.xiaojiawei.hs.sdk.PluginDescriptor
import java.nio.file.Path

/**
 * 首次初始化及每次创建会话上下文时获取当前宿主服务，类路径内置插件的 packagePath 为空。
 */
fun interface PluginContextFactory {
    @Throws(Exception::class)
    fun create(descriptor: PluginDescriptor, packagePath: Path?): PluginContext
}
