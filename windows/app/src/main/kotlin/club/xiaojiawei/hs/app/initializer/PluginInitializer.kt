package club.xiaojiawei.hs.app.initializer

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.config.pluginLogMarker
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager

/**
 * 开启游戏日志输出
 * @author 肖嘉威
 * @date 2023/7/4 11:33
 */
class PluginInitializer : AbstractInitializer() {

    public override fun exec() {
        try {
            UnifiedStrategyManager.refresh().whenComplete { _, failure ->
                if (failure != null) log.warn(failure, pluginLogMarker) { "统一策略目录加载失败" }
            }
        } catch (e: Exception) {
            log.warn(e, pluginLogMarker) { "插件加载失败" }
        }
    }

}
