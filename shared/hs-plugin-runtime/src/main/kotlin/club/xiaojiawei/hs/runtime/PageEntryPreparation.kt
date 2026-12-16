package club.xiaojiawei.hs.runtime

import java.time.Duration
import java.time.Instant

/**
 * 页面进入前的可选弹窗处理和视觉确认
 * @author 肖嘉威
 * @date 2026/11/17 19:57
 */
class PageEntryPreparation(
    val page: GamePageEnum,
    private val visual: VisualConfirmation?,
    val checkCancelled: () -> Unit,
    private val retryNavigation: () -> Unit = {},
    private val inputAllowed: () -> Boolean = { true },
    private val performInput: (() -> Unit) -> Unit = { it() },
    private val timeout: Duration = Duration.ofSeconds(30),
    private val nanoTime: () -> Long = System::nanoTime,
    private val now: () -> Instant = Instant::now,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    enum class CheckEnum { WAIT, VERIFY, HANDLED, READY }

    val requiresVisual: Boolean get() = visual != null
    var capturedAfter: Instant = now()
        private set
    private var lastClick = Long.MIN_VALUE

    /**
     * 在同一请求内完成准备；只有所属页面允许输入时才调用页面处理逻辑。
     */
    fun awaitConfirmation(prepare: () -> CheckEnum = { CheckEnum.VERIFY }) {
        checkCancelled()
        if (visual == null) return
        val deadline = nanoTime() + timeout.toNanos()
        var waitingForFrame = false
        while (true) {
            checkCancelled()
            if (nanoTime() >= deadline) {
                if (waitingForFrame || visual.waitingForResponse)
                    throw GameResponseUnavailable("${page.operation.label}等待游戏响应或新画面超时")
                throw ActionInputRejected("${page.operation.label}准备超时")
            }
            val state = if (inputAllowed()) prepare() else CheckEnum.VERIFY
            waitingForFrame = state == CheckEnum.WAIT
            checkCancelled()
            if (state == CheckEnum.READY || state == CheckEnum.VERIFY && visual.poll()) return
            if (state != CheckEnum.WAIT && !visual.waitingForResponse) retryNavigation()
            sleep(50)
        }
    }

    /**
     * 关闭已识别的弹窗；重复点击受间隔限制，点击后废弃之前的视觉证据。
     */
    fun dismiss(@Suppress("UNUSED_PARAMETER") id: String, action: () -> Unit) {
        checkCancelled()
        check(inputAllowed()) { "弹窗所属页面已改变" }
        val time = nanoTime()
        if (lastClick != Long.MIN_VALUE && time - lastClick < Duration.ofMillis(500).toNanos()) return
        performInput {
            checkCancelled()
            check(inputAllowed()) { "弹窗所属页面已改变" }
            action()
        }
        lastClick = nanoTime()
        capturedAfter = now()
        visual?.inputCompleted(capturedAfter)
    }
}
