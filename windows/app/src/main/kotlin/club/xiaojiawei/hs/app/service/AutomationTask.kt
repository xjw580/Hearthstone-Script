package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.plugin.ActionRequest
import club.xiaojiawei.hs.app.plugin.failure

/**
 * 仅向所属运行任务报告有效故障
 * @author 肖嘉威
 * @date 2026/11/19 21:26
 */
class AutomationTask private constructor(
    internal val isCurrent: () -> Boolean,
    private val onFailure: (Throwable) -> Unit,
    private val dispatch: (() -> Unit) -> Unit,
    private val parent: AutomationTask?,
) {
    constructor(
        isCurrent: () -> Boolean,
        onFailure: (Throwable) -> Unit,
        dispatch: (() -> Unit) -> Unit = { it() },
    ) : this(isCurrent, onFailure, dispatch, null)

    internal val workTask: AutomationTask get() = parent ?: this

    internal fun forPage(isOnPage: () -> Boolean): AutomationTask =
        AutomationTask({ isCurrent() && isOnPage() }, onFailure, dispatch, workTask)

    fun run(action: () -> Unit) {
        if (!isCurrent()) return
        try {
            action()
        } catch (failure: Exception) {
            if (AutomationFailure.unwrap(failure) is InterruptedException) Thread.currentThread().interrupt()
            fail(failure)
        } catch (failure: LinkageError) {
            fail(failure)
        }
    }

    fun runnable(action: () -> Unit): Runnable = Runnable { run(action) }

    fun watch(request: ActionRequest): ActionRequest {
        request.completion.whenComplete { result, failure ->
            (failure ?: result?.let(request::failure))?.let(::fail)
        }
        return request
    }

    fun fail(failure: Throwable) {
        if (isCurrent() && !AutomationFailure.isCancellation(failure)) dispatch {
            if (isCurrent()) onFailure(AutomationFailure.unwrap(failure))
        }
    }
}
