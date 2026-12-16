package club.xiaojiawei.hs.app.appender

import ch.qos.logback.classic.pattern.ClassicConverter
import ch.qos.logback.classic.spi.ILoggingEvent
import club.xiaojiawei.hs.host.logging.AppLogCategoryEnum

/**
 * 写入日志事件的来源分类。
 * @author 肖嘉威
 * @date 2026/11/27 23:53
 */
class LogCategoryConverter : ClassicConverter() {
    override fun convert(event: ILoggingEvent): String = event.appLogCategory().name
}

internal fun ILoggingEvent.appLogCategory(): AppLogCategoryEnum {
    for (marker in markerList.orEmpty()) {
        if (marker.contains(AppLogCategoryEnum.ACTION.name)) return AppLogCategoryEnum.ACTION
        if (marker.contains(AppLogCategoryEnum.PLUGIN.name)) return AppLogCategoryEnum.PLUGIN
    }
    return AppLogCategoryEnum.APPLICATION
}
