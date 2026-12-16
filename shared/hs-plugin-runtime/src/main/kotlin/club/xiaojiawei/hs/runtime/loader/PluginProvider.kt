package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.StrategyPlugin
import java.nio.file.Path

/**
 * 由宿主平台发现的策略入口，以及初始化前需要检查的包元数据。
 * @author 肖嘉威
 * @date 2026/11/26 12:45
 */
data class PluginProvider(
    val source: String,
    val packagePath: Path? = null,
    val manifest: PluginApiManifest? = null,
    val create: () -> StrategyPlugin,
)
