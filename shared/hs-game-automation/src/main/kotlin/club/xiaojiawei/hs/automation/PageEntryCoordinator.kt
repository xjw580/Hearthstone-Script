package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.ActionResult
import club.xiaojiawei.hs.runtime.PageNavigationScreen
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/**
 * 导航请求与日志入口共享本次页面准备结果
 * @author 肖嘉威
 * @date 2026/11/17 20:07
 */
class PageEntryCoordinator(private val screen: () -> PageNavigationScreen) {
    private class Navigation(val mode: String, val request: GameActionRequest) {
        val completion = CompletableFuture<ActionResult>()
        var finishedAt: PageNavigationScreen? = null
    }

    private val pending = linkedSetOf<Navigation>()
    private var latest: Navigation? = null
    private var entryState: PageNavigationScreen? = null
    private var preparation: CompletionStage<Boolean>? = null
    private var enteredRevision: Long? = null
    private var generation = 0L

    @Synchronized
    fun track(mode: String, request: GameActionRequest) {
        if (request.completion.toCompletableFuture().isCompletedExceptionally) return
        val navigation = Navigation(mode, request)
        val attempt = generation
        pending += navigation
        request.completion.whenComplete { result, failure ->
            synchronized(this) {
                navigation.finishedAt = screen()
                pending -= navigation
                if (attempt == generation) latest = navigation
            }
            if (failure != null) navigation.completion.completeExceptionally(failure)
            else navigation.completion.complete(result)
        }
    }

    @Synchronized
    fun prepare(state: PageNavigationScreen, create: () -> GameActionRequest): CompletionStage<Boolean> {
        if (screen() != state || state.pending != null) return CompletableFuture.completedFuture(false)
        val previous = preparation?.takeIf { entryState == state }?.toCompletableFuture()
        if (previous != null && !previous.isCompletedExceptionally && previous.getNow(true))
            return checkNotNull(preparation)
        val navigation = pending.firstOrNull()
            ?: latest?.takeIf {
                it.finishedAt == state && it.mode == state.current && (previous == null ||
                        !it.completion.isCompletedExceptionally &&
                        it.completion.getNow(null)?.status in setOf(
                    ActionResult.StatusEnum.CONFIRMED,
                    ActionResult.StatusEnum.EXECUTED
                ))
            }
        val attempt = generation
        val result = if (navigation != null && navigation.mode != state.current) {
            CompletableFuture.completedFuture(false)
        } else {
            val request = navigation?.request ?: create()
            val completion = navigation?.completion ?: run {
                val tracked = pending.firstOrNull { it.request === request }
                    ?: latest?.takeIf { it.request === request }
                tracked?.completion ?: request.completion
            }
            completion.thenApply { outcome ->
                if (synchronized(this) { attempt != generation } || screen() != state) false
                else outcome.status == ActionResult.StatusEnum.CONFIRMED || outcome.status == ActionResult.StatusEnum.EXECUTED
            }
        }
        entryState = state
        preparation = result
        return result
    }

    @Synchronized
    fun claim(state: PageNavigationScreen, ready: CompletionStage<Boolean>): Boolean {
        if (pending.isNotEmpty() || entryState != state || preparation !== ready || screen() != state ||
            state.pending != null || enteredRevision == state.taskRevision
        ) return false
        val result = ready.toCompletableFuture()
        if (!result.isDone || result.isCompletedExceptionally || result.getNow(false) != true) return false
        enteredRevision = state.taskRevision
        return true
    }

    @Synchronized
    fun clear() {
        generation++
        pending.clear()
        latest = null
        entryState = null
        preparation = null
        enteredRevision = null
    }
}
