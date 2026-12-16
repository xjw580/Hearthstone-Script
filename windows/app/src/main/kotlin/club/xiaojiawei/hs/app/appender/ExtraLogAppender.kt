package club.xiaojiawei.hs.app.appender

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import club.xiaojiawei.hs.host.logging.AppLogEntry
import club.xiaojiawei.hs.host.logging.AppLogLevelEnum
import java.time.Instant

/**
 * 应用日志面板的内存记录。
 *
 * @author 肖嘉威 xjw580@qq.com
 * @date 2022/9/28 上午10:11
 */
class ExtraLogAppender : AppenderBase<ILoggingEvent>() {

    internal data class Record(val entry: AppLogEntry, val error: String?)

    companion object {
        private const val HISTORY_LIMIT = 250
        private val history = ArrayDeque<Record>()
        private var lastId = 0L

        @Volatile
        internal var onChanged: (() -> Unit)? = null

        internal fun snapshot(): List<Record> = synchronized(history) { history.toList() }

        internal fun clear() = synchronized(history) { history.clear() }
    }

    override fun append(event: ILoggingEvent) {
        val level = when (event.level) {
            Level.DEBUG -> AppLogLevelEnum.DEBUG
            Level.INFO -> AppLogLevelEnum.INFO
            Level.WARN -> AppLogLevelEnum.WARN
            Level.ERROR -> AppLogLevelEnum.ERROR
            else -> return
        }
        val error = event.throwableProxy?.let { proxy ->
            proxy.message?.let { "${proxy.className}: $it" } ?: proxy.className
        }
        synchronized(history) {
            val entry = AppLogEntry(
                ++lastId, Instant.ofEpochMilli(event.timeStamp), event.appLogCategory(), level, event.formattedMessage,
            )
            if (history.size == HISTORY_LIMIT) history.removeFirst()
            history.addLast(Record(entry, error))
        }
        onChanged?.invoke()
    }
}
