package club.xiaojiawei.hs.automation

import java.util.concurrent.CancellationException

/**
 * 将输入和异步回调绑定到一次页面进入及其工作任务。
 * @author 肖嘉威
 * @date 2026/11/28 23:13
 */
class ModePageTask<State>(
    private val entered: State,
    private val current: () -> State,
) {
    fun isCurrent(): Boolean = current() == entered

    fun checkCurrent(checkWork: () -> Unit) {
        checkWork()
        if (Thread.currentThread().isInterrupted || !isCurrent()) {
            throw CancellationException("已离开当前界面或工作任务已停止")
        }
    }
}
