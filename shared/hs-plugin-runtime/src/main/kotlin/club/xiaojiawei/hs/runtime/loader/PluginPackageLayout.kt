package club.xiaojiawei.hs.runtime.loader

import java.nio.file.Files
import java.nio.file.Path

/**
 * 定位插件包目录及其入口文件。
 * @author 肖嘉威
 * @date 2026/11/29 23:52
 */
object PluginPackageLayout {
    fun directories(root: Path): List<Path> {
        if (Files.notExists(root)) return emptyList()
        return Files.list(root).use { it.filter(Files::isDirectory).sorted().iterator().asSequence().toList() }
    }

    fun archive(directory: Path): Path = directory.resolve("plugin.jar")

    fun installDirectory(root: Path, pluginId: String): Path {
        PluginCatalog.validateId(pluginId, "Plugin")
        return root.resolve(pluginId)
    }
}
