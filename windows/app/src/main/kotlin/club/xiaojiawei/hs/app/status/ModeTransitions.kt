package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.plugin.RequestScreen
import java.util.concurrent.Executors

/**
 * 按游戏日志顺序退出旧界面并分发当前界面的进入事件
 * @author 肖嘉威
 * @date 2026/11/21 12:11
 */
internal class ModeTransitions(
    private val current: () -> RequestScreen,
    private val leave: (ModeEnum?) -> Unit,
    private val enter: (RequestScreen) -> Unit,
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("mode-transitions").factory())

    fun submit(previous: ModeEnum?, destination: RequestScreen) {
        executor.execute {
            try {
                leave(previous)
            } catch (failure: Exception) {
                log.error(failure) { "退出游戏界面失败" }
            }
            try {
                if (current() == destination) enter(destination)
            } catch (failure: Exception) {
                log.error(failure) { "进入游戏界面失败" }
            }
        }
    }

    override fun close() = executor.close()
}
