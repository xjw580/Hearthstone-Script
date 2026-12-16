package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.sdk.PluginLog
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import org.slf4j.spi.LocationAwareLogger

/**
 * 以插件的标识、级别和调用位置记录宿主日志。
 * @author 肖嘉威
 * @date 2026/12/2 01:13
 */
class HostPluginLog(private val pluginId: String) : PluginLog {
    private val logger = LoggerFactory.getLogger("plugin.$pluginId") as LocationAwareLogger

    override fun log(level: PluginLog.LevelEnum, message: String, error: Throwable?) {
        val priority = when (level) {
            PluginLog.LevelEnum.DEBUG -> LocationAwareLogger.DEBUG_INT
            PluginLog.LevelEnum.INFO -> LocationAwareLogger.INFO_INT
            PluginLog.LevelEnum.WARN -> LocationAwareLogger.WARN_INT
            PluginLog.LevelEnum.ERROR -> LocationAwareLogger.ERROR_INT
        }
        logger.log(marker, HostPluginLog::class.java.name, priority, "[插件:$pluginId] $message", null, error)
    }

    override fun debug(message: String) = log(PluginLog.LevelEnum.DEBUG, message, null)
    override fun info(message: String) = log(PluginLog.LevelEnum.INFO, message, null)
    override fun warn(message: String) = log(PluginLog.LevelEnum.WARN, message, null)
    override fun error(message: String, error: Throwable?) = log(PluginLog.LevelEnum.ERROR, message, error)

    private companion object {
        val marker = MarkerFactory.getMarker("PLUGIN")
    }
}
