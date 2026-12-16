package club.xiaojiawei.hs.runtime

import org.slf4j.LoggerFactory
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 在游戏仍可操作时尝试取消匹配并等待大厅稳定
 * @author 肖嘉威
 * @date 2026/11/19 21:35
 */
class MatchingCancellation(
    private val checkCurrent: () -> Unit,
    private val gameClosed: () -> Boolean,
    private val gameStarted: () -> Boolean,
    private val matchingVisible: () -> Boolean?,
    private val lobbyVisible: () -> Boolean,
    private val clickCancel: () -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
    private val wait: () -> Unit = { Thread.sleep(100) },
    private val exclusive: (() -> Unit) -> Unit = { it() },
) {
    fun run(): Boolean {
        checkCurrent()
        if (gameClosed() || gameStarted()) return true
        exclusive {
            checkCurrent()
            if (!gameClosed() && !gameStarted() && matchingVisible() == true) {
                checkCurrent()
                if (!gameClosed() && !gameStarted()) clickCancel()
            }
        }
        val deadline = nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var stable = 0
        while (nanoTime() < deadline) {
            checkCurrent()
            if (gameClosed() || gameStarted()) return true
            if (matchingVisible() == false && lobbyVisible()) stable++ else stable = 0
            if (stable >= 5) return true
            wait()
        }
        return false
    }

    companion object {
        fun onHandoff(isCancellation: (Throwable) -> Boolean, confirm: () -> Boolean): Boolean =
            try {
                confirm()
            } catch (failure: Exception) {
                if (isCancellation(failure)) throw failure
                LoggerFactory.getLogger(MatchingCancellation::class.java).warn("取消匹配未确认，保留当前单局计划", failure)
                false
            }

        fun cancel(
            queued: PageNavigationScreen,
            screen: () -> PageNavigationScreen,
            checkCurrent: () -> Unit,
            gameClosed: () -> Boolean,
            prepareVisual: (ConfirmationOperationEnum, () -> Unit) -> VisualConfirmation,
            click: (PageControlRef, () -> Unit) -> Unit,
            exclusive: (() -> Unit) -> Unit,
        ): Boolean {
            fun gameStarted() = screen().let {
                it.current == GameScreenEnum.GAMEPLAY.name || it.pending == GameScreenEnum.GAMEPLAY.name
            }
            checkCurrent()
            if (gameStarted() || gameClosed()) return true
            if (screen() != queued || queued.pending != null) return false
            val page = when (queued.current) {
                GamePageEnum.BACON.mode -> GamePageEnum.BACON
                GamePageEnum.TOURNAMENT.mode -> GamePageEnum.TOURNAMENT
                GamePageEnum.FRIENDLY.mode -> GamePageEnum.FRIENDLY
                else -> throw IllegalStateException("无法确认匹配所在界面")
            }
            val battlegrounds = page == GamePageEnum.BACON
            val queue = if (battlegrounds) LobbyMatching.BATTLEGROUNDS else LobbyMatching.TOURNAMENT
            val operation = if (battlegrounds) ConfirmationOperationEnum.START_MATCHING_BACON
                else ConfirmationOperationEnum.START_MATCHING
            return prepareVisual(operation, checkCurrent).use { matching ->
                prepareVisual(page.operation, checkCurrent).use { lobby ->
                    MatchingCancellation(
                        checkCurrent, gameClosed, ::gameStarted, matching::current,
                        lobbyVisible = {
                            screen().let { it.current == page.mode && it.pending == null } && lobby.current() == true
                        },
                        clickCancel = {
                            try {
                                click(queue.cancelControl) {
                                    checkCurrent()
                                    if (screen() != queued) throw CancellationException("匹配界面已改变")
                                }
                            } catch (cancelled: CancellationException) {
                                checkCurrent()
                                if (!gameStarted()) throw cancelled
                            }
                        },
                        exclusive = exclusive,
                    ).run()
                }
            }
        }
    }
}
