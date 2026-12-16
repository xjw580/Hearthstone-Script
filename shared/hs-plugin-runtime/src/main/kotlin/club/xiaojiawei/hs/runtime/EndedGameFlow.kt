package club.xiaojiawei.hs.runtime

/**
 * 在对局结束后点击继续，直到页面离场。
 * @author 肖嘉威
 * @date 2026/11/26 16:35
 */
class EndedGameFlow(
    private val allowed: () -> Boolean,
    private val exclusive: (() -> Unit) -> Unit = { it() },
    private val prepareClick: () -> (() -> Unit),
) {
    private var armed = false

    @Synchronized
    fun arm() {
        armed = true
    }

    @Synchronized
    fun cancel() {
        armed = false
    }

    @Synchronized
    fun tick(): Boolean {
        if (!armed) return false
        exclusive {
            if (!allowed()) {
                cancel()
                return@exclusive
            }
            val click = prepareClick()
            if (!allowed()) {
                cancel()
                return@exclusive
            }
            click()
        }
        return armed
    }
}
