package club.xiaojiawei.hs.automation


import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.*
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.io.Closeable
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 日志独立更新、按订阅检测新画面的交互观察服务
 * @author 肖嘉威
 * @date 2026/10/28 21:50
 */
class InteractionVisualService<F : Any>(
    private val onObservation: (VisualObservation, Long) -> Unit,
    private val detector: InteractionVisualSource<F>,
    private val acquireFrames: (Long) -> InteractionFrameLease<F>,
    private val clock: Clock = Clock.systemUTC(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val classifyFailure: (Exception, Long) -> InteractionState = { failure, _ -> ActionSources.observationFailure(failure) },
    private val onMeasurement: (InteractionKey, InteractionState, Long?) -> Unit = { _, _, _ -> },
    private val logMeasurements: () -> Boolean = { false },
) : AutoCloseable {
    private val lock = Any()
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "interaction-visual").apply { isDaemon = true }
    }
    private var current: Context? = null
    private val watches = mutableMapOf<Long, Watch>()
    private var nextWatch = 0L
    private var demandVersion = 0L
    private var task: ScheduledFuture<*>? = null
    private var polling = false
    private var lease: InteractionFrameLease<F>? = null
    private var leaseInterval: Long? = null
    private var lastFrameId: Long? = null
    private var lastFrameSnapshot: GameSnapshot? = null
    private val frameStates = mutableMapOf<InteractionKey, InteractionState>()
    private var semanticRevision = 0L
    private val measuredStates = mutableMapOf<InteractionKey, Measurement>()
    private var closed = false
    private var published = VisualObservation.unavailable("没有视觉观察请求")
    private var ordinaryCursor = 0
    private var detectedRevision = -1L
    private val reportedFailures = mutableSetOf<String>()

    fun update(snapshot: GameSnapshot, playerId: Int?) = synchronized(lock) {
        if (!closed) {
            if (current?.snapshot?.version != snapshot.version || current?.playerId != playerId) measuredStates.clear()
            current = Context(snapshot, playerId)
        }
    }

    fun latest(): VisualObservation = synchronized(lock) { published }

    fun watch(entityId: Int, interaction: InteractionKindEnum): AutoCloseable =
        subscribe(setOf(InteractionKey(entityId, interaction)), 33)

    fun observe(keys: Set<InteractionKey>, enabled: () -> Boolean = { true }): AutoCloseable =
        subscribe(keys, 100, enabled)

    private fun subscribe(
        keys: Set<InteractionKey>, intervalMillis: Long, enabled: () -> Boolean = { true }
    ): AutoCloseable {
        if (keys.isEmpty()) return Closeable { }
        val id = synchronized(lock) {
            check(!closed) { "视觉观察服务已关闭" }
            val context = current ?: throw IOException("日志观测尚未就绪")
            if (context.playerId == null) throw IOException("本方身份尚未确定")
            val previousKeys = watches.values.flatMap { it.keys }.toSet()
            val id = ++nextWatch
            watches[id] = Watch(keys.toSet(), intervalMillis, enabled, nanoTime())
            demandVersion++
            if (previousKeys != watches.values.flatMap { it.keys }.toSet()) measuredStates.clear()
            id
        }
        publishDemand()
        synchronized(lock) {
            schedulePoll(0)
        }
        var released = false
        return Closeable {
            val changed = synchronized(lock) {
                if (released) false else {
                    released = true
                    val previousKeys = watches.values.flatMap { it.keys }.toSet()
                    watches.remove(id)
                    demandVersion++
                    if (previousKeys != watches.values.flatMap { it.keys }.toSet()) measuredStates.clear()
                    if (watches.isEmpty()) {
                        task?.cancel(false)
                        task = null
                    }
                    if (!closed) worker.execute(::releaseIfUnused)
                    !closed
                }
            }
            if (changed) publishDemand()
        }
    }

    private fun schedulePoll(delayNanos: Long) {
        if (closed || watches.isEmpty() || polling) return
        task?.cancel(false)
        task = worker.schedule(::runPoll, delayNanos.coerceAtLeast(0), TimeUnit.NANOSECONDS)
    }

    private fun runPoll() {
        synchronized(lock) {
            if (closed || watches.isEmpty()) return
            polling = true
            task = null
        }
        try {
            poll()
        } finally {
            synchronized(lock) {
                polling = false
                val next = watches.values.filter { it.enabled() }.minOfOrNull { it.nextPollAt }
                schedulePoll(next?.minus(nanoTime()) ?: 33_000_000L)
            }
        }
    }

    private fun publishDemand() {
        val (result, revision) = synchronized(lock) {
            if (closed) return
            val keys = watches.values.flatMap { it.keys }.toSet()
            val result = when {
                keys.isEmpty() -> VisualObservation.unavailable("没有视觉观察请求")
                published.unavailableReason == null && keys == published.interactions.keys -> return
                else -> VisualObservation(
                    null, null, current?.snapshot?.version,
                    keys.associateWith { InteractionState(ReadinessEnum.UNKNOWN, reason = "等待新画面") })
            }
            published = result
            result to ++semanticRevision
        }
        onObservation(result, revision)
    }

    private fun poll() {
        if (detectedRevision != detector.ruleRevision) {
            frameStates.clear()
            reportedFailures.clear()
            detectedRevision = detector.ruleRevision
        }
        val start = nanoTime()
        val work = synchronized(lock) {
            val context = current ?: return
            if (closed || watches.isEmpty()) return
            if (context.playerId == null) return@synchronized null
            val activeWatches = watches.values.filter { it.enabled() }
            if (activeWatches.isEmpty()) null else {
                val interval = activeWatches.minOf { it.intervalMillis }
                val due = activeWatches.filter { start >= it.nextPollAt }
                if (due.isEmpty()) return
                due.forEach { it.nextPollAt = start + it.intervalMillis * 1_000_000L }
                val dueKeys = due.flatMap { it.keys }.toSet()
                Work(
                    context, activeWatches.flatMap { it.keys }.toSet(), dueKeys,
                    activeWatches.filter { it.intervalMillis == 33L }.flatMap { it.keys }.toSet().intersect(dueKeys),
                    interval, demandVersion, activeWatches,
                )
            }
        }
        if (work == null) {
            releaseLease()
            return
        }
        val ordinary = work.dueKeys.filterNot { it in work.priorityKeys }
        val offset = if (ordinary.isEmpty()) 0 else ordinaryCursor % ordinary.size
        val ordered = work.priorityKeys + ordinary.drop(offset) + ordinary.take(offset)
        val states =
            work.keys.associateWith { InteractionState(ReadinessEnum.UNKNOWN, reason = "等待本帧检测") }.toMutableMap()
        val measured = mutableSetOf<InteractionKey>()
        var publishedCount = 0
        var frame: InteractionFrame<F>? = null
        try {
            for (key in ordered) {
                if (!active(work)) return
                try {
                    detector.prepareSource(work.context.snapshot, checkNotNull(work.context.playerId), key)
                } catch (failure: Exception) {
                    if (key !in work.priorityKeys) ordinaryCursor = (ordinary.indexOf(key) + 1) % ordinary.size
                    states[key] = sourceFailure(key, failure)
                    measured += key
                    if (key in work.priorityKeys) {
                        publishFrame(work, frame, states, measured)
                        publishedCount = measured.size
                    }
                    continue
                }
                if (!active(work)) return
                if (frame == null) {
                    if (leaseInterval != work.intervalMillis) {
                        val opened = acquireFrames(work.intervalMillis)
                        val previous = lease
                        lease = opened
                        leaseInterval = work.intervalMillis
                        previous?.close()
                    }
                    if (!active(work)) {
                        releaseIfUnused()
                        return
                    }
                    frame = checkNotNull(lease).latest()
                    if (frame == null) {
                        frameStates.clear()
                        lastFrameId = null
                        synchronized(lock) { measuredStates.clear() }
                        val failure = lease?.captureFailure
                        if (failure == null) publishFrame(work, null, states, measured)
                        else {
                            states.replaceAll { _, _ -> failed(failure) }
                            publish(
                                work, VisualObservation(
                                    null, null, work.context.snapshot.version, states,
                                    "游戏画面读取失败：${failure.message}"
                                )
                            )
                        }
                        return
                    }
                    if (frame.id != lastFrameId || lastFrameSnapshot !== work.context.snapshot) {
                        frameStates.clear()
                        lastFrameId = frame.id
                        lastFrameSnapshot = work.context.snapshot
                    }
                    frameStates.forEach { (knownKey, state) -> if (knownKey in states) states[knownKey] = state }
                }
                if (!active(work)) return
                if (key in frameStates) continue
                if (key !in work.priorityKeys) ordinaryCursor = (ordinary.indexOf(key) + 1) % ordinary.size
                states[key] = try {
                    detector.source(frame.value, work.context.snapshot, checkNotNull(work.context.playerId), key)
                } catch (failure: Exception) {
                    sourceFailure(key, failure)
                }
                frameStates[key] = states.getValue(key)
                measured += key
                if (key in work.priorityKeys || Duration.between(frame.capturedAt, clock.instant()).toMillis() >= 100) {
                    publishFrame(work, frame, states, measured)
                    publishedCount = measured.size
                }
            }
            if (measured.size > publishedCount)
                publishFrame(work, frame, states, measured)
            if (states.values.none { it.availability == VisualAvailabilityEnum.AVAILABLE }) releaseLease()
        } catch (failure: Exception) {
            states.replaceAll { _, state -> if (state.availability == VisualAvailabilityEnum.AVAILABLE) failed(failure) else state }
            publish(
                work, VisualObservation(
                    null, null, work.context.snapshot.version, states,
                    "游戏画面读取或检测失败：${failure.message}"
                )
            )
        } finally {
            frame?.close()
        }
    }

    private fun publishFrame(
        work: Work,
        frame: InteractionFrame<F>?,
        states: Map<InteractionKey, InteractionState>,
        measured: Set<InteractionKey>
    ) {
        val expired = frame != null && lease?.isCurrent(frame) != true
        val currentStates = if (expired) states.mapValues { (_, state) ->
            if (state.availability == VisualAvailabilityEnum.AVAILABLE)
                InteractionState(ReadinessEnum.UNKNOWN, reason = "游戏画面已过期") else state
        } else states
        publish(
            work, VisualObservation(frame?.id, frame?.capturedAt, work.context.snapshot.version, currentStates),
            if (expired) work.keys else measured
        )
    }

    private fun failed(failure: Exception): InteractionState = classifyFailure(failure, detector.ruleRevision)

    private fun sourceFailure(key: InteractionKey, failure: Exception): InteractionState {
        val state = failed(failure)
        val detail = state.reason.ifBlank { failure.javaClass.simpleName }
        if (reportedFailures.add(detail)) {
            log.warn(actionMarker, "跳过来源采色检测：操作={}，来源={}，原因={}", key.kind, key.entityId, detail)
        }
        return state
    }

    private fun active(work: Work): Boolean = synchronized(lock) {
        !closed && demandVersion == work.demandVersion && current?.snapshot?.version == work.context.snapshot.version &&
                current?.playerId == work.context.playerId && work.watches.all { it.enabled() }
    }

    private fun releaseIfUnused() {
        if (synchronized(lock) { closed || watches.values.none { it.enabled() } }) releaseLease()
    }

    private fun releaseLease() {
        val previous = lease
        lease = null
        leaseInterval = null
        lastFrameId = null
        lastFrameSnapshot = null
        frameStates.clear()
        previous?.close()
    }

    private fun publish(work: Work, result: VisualObservation, measured: Set<InteractionKey> = work.keys) {
        val revision = synchronized(lock) {
            if (!active(work)) return
            if (measured.any { measuredStates[it]?.state != result.interactions[it] } ||
                published.unavailableReason != result.unavailableReason)
                semanticRevision++
            val logEnabled = logMeasurements()
            measured.forEach { key ->
                val state = result.interactions[key] ?: return@forEach
                val previous = measuredStates.put(key, Measurement(state, logEnabled))
                if (logEnabled && (previous?.logged != true || previous.state != state)) {
                    onMeasurement(key, state, result.frameId)
                }
            }
            published = result
            semanticRevision
        }
        onObservation(result, revision)
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            task?.cancel(false)
            watches.clear()
            measuredStates.clear()
            demandVersion++
            published = VisualObservation.unavailable("视觉观察服务已关闭")
            worker.execute {
                try {
                    releaseLease()
                } finally {
                    detector.close()
                }
            }
            worker.shutdown()
        }
    }

    private data class Measurement(val state: InteractionState, val logged: Boolean)
    private data class Context(val snapshot: GameSnapshot, val playerId: Int?)
    private data class Watch(
        val keys: Set<InteractionKey>, val intervalMillis: Long, val enabled: () -> Boolean, var nextPollAt: Long
    )

    private data class Work(
        val context: Context,
        val keys: Set<InteractionKey>,
        val dueKeys: Set<InteractionKey>,
        val priorityKeys: Set<InteractionKey>,
        val intervalMillis: Long,
        val demandVersion: Long,
        val watches: List<Watch>
    )

    private companion object {
        val log = LoggerFactory.getLogger(InteractionVisualService::class.java)
        val actionMarker = MarkerFactory.getMarker("ACTION")
    }
}

/**
 * 提供交互检测所需的画面采样能力。
 * @author 肖嘉威
 * @date 2026/11/28 22:58
 */
interface InteractionVisualSource<F : Any> : AutoCloseable {
    val ruleRevision: Long get() = 0
    fun prepareSource(snapshot: GameSnapshot, playerId: Int, key: InteractionKey) {}
    fun source(frame: F, snapshot: GameSnapshot, playerId: Int, key: InteractionKey): InteractionState
    override fun close() {}
}

/**
 * 交互检测期间持有的画面。
 * @author 肖嘉威
 * @date 2026/11/28 22:58
 */
data class InteractionFrame<F : Any>(
    val id: Long,
    val capturedAt: Instant,
    val value: F,
    private val release: () -> Unit = {},
) : AutoCloseable {
    override fun close() = release()
}

/**
 * 交互检测对宿主最新画面的订阅。
 * @author 肖嘉威
 * @date 2026/11/28 22:58
 */
interface InteractionFrameLease<F : Any> : AutoCloseable {
    val captureFailure: Exception? get() = null
    fun latest(): InteractionFrame<F>?
    fun isCurrent(frame: InteractionFrame<F>): Boolean
    override fun close() {}
}
