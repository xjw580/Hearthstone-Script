package club.xiaojiawei.hs.host.update

import java.io.InterruptedIOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

object ReleaseCheckSchedule {
    const val INITIAL_DELAY_HOURS = 1L
    const val INTERVAL_HOURS = 6L
}

data class ReleaseCheckKey(
    val installedVersion: String,
    val sourceId: String,
    val preview: Boolean = false,
)

sealed interface ReleaseCheckResult {
    data class Found(val update: ReleaseUpdate?) : ReleaseCheckResult
    data class Failed(val cause: Exception, val previous: ReleaseUpdate?) : ReleaseCheckResult
    data object Superseded : ReleaseCheckResult
}

/**
 * 合并并行的版本查询，按更新源保留结果并去重提醒。
 * @author 肖嘉威
 * @date 2026/12/3 00:47
 */
class ReleaseCheckCoordinator(
    private val readCached: (ReleaseCheckKey) -> ReleaseUpdate? = { null },
    private val writeCached: (ReleaseCheckKey, ReleaseUpdate?) -> Unit = { _, _ -> },
    private val readNotified: () -> String? = { null },
    private val writeNotified: (String) -> Unit = { },
) {
    private data class Flight(
        val generation: Long,
        val result: CompletableFuture<ReleaseCheckResult> = CompletableFuture(),
    )

    private val lock = Any()
    private val flights = mutableMapOf<ReleaseCheckKey, Flight>()
    private val cache = mutableMapOf<ReleaseCheckKey, ReleaseUpdate?>()
    private val confirmed = mutableSetOf<ReleaseCheckKey>()
    private var generation = 0L
    private val notified by lazy {
        readNotified().orEmpty().lineSequence().filter(String::isNotBlank).toMutableSet()
    }

    fun invalidate(clearCache: Boolean = false) {
        synchronized(lock) {
            generation++
            flights.clear()
            confirmed.clear()
            if (clearCache) cache.clear()
        }
    }

    fun cached(key: ReleaseCheckKey): ReleaseUpdate? = synchronized(lock) {
        cachedLocked(key)
    }

    /**
     * 从后台线程调用。相同查询合并；更新源改变后的查询结果不发布。
     */
    fun check(
        key: ReleaseCheckKey,
        currentKey: () -> ReleaseCheckKey,
        lookup: () -> ReleaseUpdate?,
    ): ReleaseCheckResult {
        val (flight, owner) = synchronized(lock) {
            if (key != currentKey()) return ReleaseCheckResult.Superseded
            val existing = flights[key]
            if (existing != null) existing to false
            else Flight(generation).also { flights[key] = it } to true
        }
        if (owner) {
            try {
                val result = try {
                    ReleaseCheckResult.Found(lookup())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cancelled: InterruptedException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (failure is InterruptedIOException && Thread.currentThread().isInterrupted) throw failure
                    ReleaseCheckResult.Failed(failure, null)
                }
                synchronized(lock) {
                    val published = if (flight.generation != generation || key != currentKey()) {
                        ReleaseCheckResult.Superseded
                    } else when (result) {
                        is ReleaseCheckResult.Found -> {
                            cache[key] = result.update
                            writeCached(key, result.update)
                            confirmed.add(key)
                            result
                        }
                        is ReleaseCheckResult.Failed -> result.copy(previous = cachedLocked(key))
                        ReleaseCheckResult.Superseded -> ReleaseCheckResult.Superseded
                    }
                    if (flights[key] === flight) flights.remove(key)
                    flight.result.complete(published)
                }
            } catch (failure: Throwable) {
                synchronized(lock) {
                    if (flights[key] === flight) flights.remove(key)
                    flight.result.completeExceptionally(failure)
                }
                throw failure
            }
        }
        val result = try {
            flight.result.get()
        } catch (failure: ExecutionException) {
            throw (failure.cause ?: failure)
        }
        return synchronized(lock) {
            if (flight.generation == generation && key == currentKey()) result
            else ReleaseCheckResult.Superseded
        }
    }

    fun notifyOnce(
        key: ReleaseCheckKey,
        update: ReleaseUpdate,
        currentKey: () -> ReleaseCheckKey,
        post: (ReleaseUpdate) -> Boolean,
    ): Boolean = synchronized(lock) {
        val version = update.version.trim().removePrefix("v")
        if (key != currentKey() || key !in confirmed || cachedLocked(key) != update || version in notified || !post(update)) {
            return@synchronized false
        }
        notified += version
        writeNotified(notified.joinToString("\n"))
        true
    }

    private fun cachedLocked(key: ReleaseCheckKey): ReleaseUpdate? {
        if (key !in cache) cache[key] = readCached(key)
        return cache[key]
    }
}
