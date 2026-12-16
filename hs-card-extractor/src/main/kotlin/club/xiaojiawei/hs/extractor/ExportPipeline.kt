/**
 * 通过有界生产消费队列执行可取消的原画导出。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class ImageExportStatusEnum { WRITTEN, SKIPPED, MISSING }
data class CardExportResult(val card: CardInfo, val imageStatus: ImageExportStatusEnum)

internal class ExportCancellation {
    private val requested = AtomicBoolean()
    val isCancelled: Boolean get() = requested.get()
    fun cancel() { requested.set(true) }
    fun check() {
        if (isCancelled || Thread.currentThread().isInterrupted) throw CancellationException("Card export cancelled")
    }
}

/** 取消操作会等待生产端与消费端全部停止后完成。 */
class ExportTask internal constructor(private val cancellation: ExportCancellation) {
    private val future = CompletableFuture<ExportReport>()
    private val lock = Any()
    private lateinit var coordinator: Thread
    val completion: CompletionStage<ExportReport> get() = future.minimalCompletionStage()
    val isDone: Boolean get() = future.isDone

    fun cancel(): Boolean = synchronized(lock) {
        if (future.isDone || cancellation.isCancelled) false else {
            cancellation.cancel()
            coordinator.interrupt()
            true
        }
    }

    fun await(): ExportReport = try { future.get() }
    catch (exc: ExecutionException) { throw CompletionException(exc.cause ?: exc) }

    internal fun start(work: () -> ExportReport): ExportTask {
        coordinator = Thread({
            try {
                cancellation.check()
                val report = work()
                synchronized(lock) {
                    cancellation.check()
                    future.complete(report)
                }
            } catch (exc: Throwable) {
                val failure = if (cancellation.isCancelled && exc !is CancellationException)
                    CancellationException("Card export cancelled").also { it.initCause(exc) } else exc
                synchronized(lock) { future.completeExceptionally(failure) }
            }
        }, "card-export-coordinator")
        coordinator.start()
        return this
    }
}

/** 生产端运行于调用线程；有界队列限制生产速度及同时保留的资源包数量。 */
internal class BoundedExportPipeline<T : Any>(
    private val consumerCount: Int,
    private val capacity: Int,
    private val cancellation: ExportCancellation
) {
    fun run(produce: ((T) -> Unit, () -> Unit) -> Unit, consume: (T, () -> Unit) -> Unit) {
        require(consumerCount > 0 && capacity > 0)
        val queue = ArrayBlockingQueue<T>(capacity)
        val producerDone = AtomicBoolean()
        val stopping = AtomicBoolean()
        val failure = AtomicReference<Throwable?>()
        fun check() {
            failure.get()?.let { throw it }
            cancellation.check()
        }
        val runId = sequence.incrementAndGet()
        val consumers = List(consumerCount) { index ->
            Thread({
                try {
                    while (!stopping.get()) {
                        check()
                        val item = queue.poll(100, TimeUnit.MILLISECONDS)
                        if (item != null) consume(item, ::check)
                        else if (producerDone.get()) break
                    }
                } catch (exc: Throwable) {
                    if (!stopping.get() && !cancellation.isCancelled) failure.compareAndSet(null, exc)
                }
            }, "card-export-$runId-consumer-${index + 1}")
        }
        var interrupted = false
        try {
            consumers.forEach(Thread::start)
            produce({ item ->
                while (true) {
                    check()
                    if (queue.offer(item, 100, TimeUnit.MILLISECONDS)) break
                }
                check()
            }, ::check)
            producerDone.set(true)
            for (consumer in consumers) while (consumer.isAlive) {
                check()
                consumer.join(100)
            }
            check()
        } catch (exc: InterruptedException) {
            interrupted = true
            cancellation.cancel()
            throw CancellationException("Card export interrupted").also { it.initCause(exc) }
        } finally {
            interrupted = Thread.interrupted() || interrupted
            stopping.set(true)
            producerDone.set(true)
            queue.clear()
            consumers.forEach(Thread::interrupt)
            for (consumer in consumers) while (consumer.isAlive) {
                try { consumer.join() }
                catch (_: InterruptedException) { interrupted = true; cancellation.cancel() }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    companion object { private val sequence = AtomicInteger() }
}
