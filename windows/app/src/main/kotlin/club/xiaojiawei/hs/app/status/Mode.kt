package club.xiaojiawei.hs.app.status

import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.listener.log.GameObservationService
import club.xiaojiawei.hs.app.plugin.RequestScreen
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.runtime.PageNavigationScreen
import club.xiaojiawei.hs.runtime.ScreenModeLog
import java.util.concurrent.TimeUnit

/**
 * 游戏当前模式（界面）
 * @author 肖嘉威
 * @date 2022/11/25 0:09
 */
object Mode {

    internal val screenLog = ScreenModeLog { delay, report ->
        val task = EXTRA_THREAD_POOL.schedule(report, delay, TimeUnit.MILLISECONDS)
        Runnable { task.cancel(false) }
    }

    @Volatile
    private var screen = PageNavigationScreen(null, null, 0)
    private val transitions = ModeTransitions(
        ::requestScreen,
        leave = { previous ->
            AbstractModeStrategy.cancelAllTask()
            previous?.modeStrategy?.afterLeave()
        },
        enter = { state -> state.current?.modeStrategy?.entering(state) },
    )

    internal fun stopTask() {
        screenLog.preparing(null)
    }

    val currMode: ModeEnum? get() = screen.current?.let(ModeEnum::valueOf)
    val nextMode: ModeEnum? get() = screen.pending?.let(ModeEnum::valueOf)
    val prevMode: ModeEnum? get() = screen.previous?.let(ModeEnum::valueOf)

    fun requestScreen(): RequestScreen = screen.request()

    private fun PageNavigationScreen.request() =
        RequestScreen(current?.let(ModeEnum::valueOf), pending?.let(ModeEnum::valueOf), revision, taskRevision)

    @Synchronized
    internal fun observe(state: PageNavigationScreen, producer: String?, caughtUp: Boolean) {
        val gameplay = GameObservationService.gameplayScreen
        if (!caughtUp || producer == null) {
            if (producer == null || state.current == null) reset() else gameplay.setCaughtUp(false)
            return
        }
        val previous = screen
        if (previous.inGameplay && previous.revision != state.revision) gameplay.clear()
        if (!state.inGameplay) gameplay.left(producer.takeIf { state.hasGameplaySource })
        screen = state
        if (state.inGameplay) gameplay.entered(producer)
        gameplay.setCaughtUp(true)
        if (previous.current != state.current || previous.revision != state.revision) {
            transitions.submit(previous.current?.let(ModeEnum::valueOf), state.request())
        } else if (previous.taskRevision != state.taskRevision) {
            AbstractModeStrategy.cancelAllTask()
            if (state.pending == null) reenter()
        }
    }

    internal fun reenter() {
        val state = requestScreen()
        if (state.current != null && state.pending == null && state.current != ModeEnum.GAMEPLAY) {
            transitions.submit(null, state)
        }
    }

    @Synchronized
    fun reset() {
        GameObservationService.gameplayScreen.clear()
        val previous = screen
        if (previous.current == null && previous.pending == null) return
        if (previous.pending != null) AbstractModeStrategy.cancelAllTask()
        screenLog.reset(previous.current != null)
        screen = PageNavigationScreen(null, null, previous.revision + 1, taskRevision = previous.taskRevision + 1)
        transitions.submit(previous.current?.let(ModeEnum::valueOf), screen.request())
    }

}
