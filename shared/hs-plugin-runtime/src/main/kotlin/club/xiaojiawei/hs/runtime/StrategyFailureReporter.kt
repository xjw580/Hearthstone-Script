package club.xiaojiawei.hs.runtime

import org.slf4j.LoggerFactory
import java.util.concurrent.CompletionException

/**
 * 记录当前策略的停止原因并向宿主报告故障。
 * @author 肖嘉威
 * @date 2026/11/29 20:05
 */
class StrategyFailureReporter(private val onFailure: (Throwable) -> Unit = ::logStopped) {
    private var observedFailure: Throwable? = null

    @Volatile
    var message: String = ""
        private set

    fun observe(failure: Throwable?) {
        val cause = synchronized(this) {
            if (failure == null || failure === observedFailure) return
            observedFailure = failure
            record(failure)
        }
        notifyFailure(cause)
    }

    fun report(error: Throwable) {
        notifyFailure(record(error))
    }

    private fun record(error: Throwable): Throwable {
        val failure = unwrap(error)
        message = "统一策略停止：${failure.message ?: failure.javaClass.simpleName}"
        return failure
    }

    private fun notifyFailure(failure: Throwable) {
        try {
            onFailure(failure)
        } catch (reportFailure: Throwable) {
            if (reportFailure !== failure) failure.addSuppressed(reportFailure)
        }
    }

    @Synchronized
    fun reset() {
        observedFailure = null
        message = ""
    }

    companion object {
        fun logStopped(failure: Throwable) {
            LoggerFactory.getLogger(StrategyFailureReporter::class.java).warn("统一策略停止", failure)
        }

        fun unwrap(error: Throwable): Throwable {
            var current = error
            while (current is CompletionException && current.cause != null) current = current.cause!!
            return current
        }
    }
}
