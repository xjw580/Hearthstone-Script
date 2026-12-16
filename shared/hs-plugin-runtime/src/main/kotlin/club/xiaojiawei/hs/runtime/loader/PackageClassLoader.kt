/**
 * @author 肖嘉威
 * @date 2026/10/24
 */
package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.StrategyPlugin
import java.io.IOException
import java.net.URL
import java.net.URLClassLoader
import java.util.*

/** 优先从父加载器共享 SDK、语言运行库和 JavaFX 类型；插件 SPI 资源仅从当前包发现。 */
internal class PackageClassLoader(urls: Array<URL>, parent: ClassLoader) : URLClassLoader(urls, parent) {
    @Throws(IOException::class)
    override fun getResources(name: String): Enumeration<URL> {
        return if (PLUGIN_SPI == name) findResources(name) else super.getResources(name)
    }

    override fun getResource(name: String): URL? {
        return if (PLUGIN_SPI == name) findResource(name) else super.getResource(name)
    }

    companion object {
        private val PLUGIN_SPI = "META-INF/services/" + StrategyPlugin::class.java.getName()
    }
}
