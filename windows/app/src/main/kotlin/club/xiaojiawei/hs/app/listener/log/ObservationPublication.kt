package club.xiaojiawei.hs.app.listener.log

internal fun <T : Any, R : Any> observationPoll(
    monitor: Any,
    owner: T,
    currentOwner: () -> T?,
    read: (T) -> R?,
    publish: (R) -> Unit,
    onFailure: (Throwable) -> Unit,
): Runnable = Runnable {
    try {
        val cycle = synchronized(monitor) {
            if (currentOwner() !== owner) return@Runnable
            read(owner) ?: return@Runnable
        }
        publish(cycle)
    } catch (failure: Throwable) {
        publishCurrentObservation(monitor, owner, currentOwner) { onFailure(failure) }
    }
}

/**
 * 读取器替换与当前观测发布共用监视锁，防止旧读取器发布失效状态。
 * 发布回调仅通知宿主观测条件；插件、统计、界面及导航回调在锁外执行。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal fun <T : Any> publishCurrentObservation(
    monitor: Any,
    owner: T,
    currentOwner: () -> T?,
    publish: () -> Unit,
): Boolean = synchronized(monitor) {
    if (currentOwner() !== owner) false
    else {
        publish()
        true
    }
}
