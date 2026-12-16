package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.common.util.isFalse
import java.util.concurrent.CancellationException

/**
 * @author 肖嘉威
 * @date 2024/9/8 17:02
 */
class LRunnable(private val ignoreInterrupted: Boolean = false, private var task: Runnable?) : Runnable {

    override fun run() {
        try {
            task?.run()
        } catch (e: Exception) {
            if (e is InterruptedException) {
                ignoreInterrupted.isFalse {
                    log.warn(e) { "操作中断" }
                }
            } else if (e is CancellationException) {
                log.warn(e) { "操作取消" }
            } else {
                log.error(e) { "发生错误" }
            }
        }
    }

}