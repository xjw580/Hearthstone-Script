package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.visual.PageControls

/**
 * 持续尝试关闭登录页上的启动提示，直到页面任务失效。
 * @author 肖嘉威
 * @date 2026/11/28 22:56
 */
object LoginPageFlow {
    fun run(checkCurrent: () -> Unit, click: (PageControlRef) -> Unit, delay: (Long) -> Unit) {
        checkCurrent()
        delay(1_000)
        repeat(7) {
            checkCurrent()
            click(PageControls.Login.CLOSE_DAILY_QUEST)
            delay(2_000)
        }
        while (true) {
            checkCurrent()
            click(PageControls.Login.CONFIRM_CARD_ADJUSTMENT)
            delay(2_000)
        }
    }
}
