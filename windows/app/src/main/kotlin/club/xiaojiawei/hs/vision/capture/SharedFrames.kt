package club.xiaojiawei.hs.vision.capture

import java.awt.image.BufferedImage
import java.io.Closeable
import java.io.IOException
import java.time.Clock
import java.time.Instant

/**
 * 按需求共享新帧，只保留最新画面
 * @author 肖嘉威
 * @date 2026/11/10 00:24
 */
class SharedFrames(
    private val openSource: () -> FrameSource,
    private val nanoTime: () -> Long = System::nanoTime,
    private val clock: Clock = Clock.systemUTC(),
    private val gate: CaptureGate = CaptureGate.OPEN,
    private val onCloseFailure: (IOException) -> Unit = {},
) {
    private val users = mutableMapOf<Long, Long>()
    private var nextUser = 0L
    private var source: FrameSource? = null
    private var latest: SharedFrame? = null
    private var sequence = 0L
    private var nextReadAt = Long.MIN_VALUE
    private var lastSourceSequence: Long? = null
    private var captureFailure: IOException? = null
    private var permission = CaptureGate.Permit()
    private var needsBoundary = false

    private fun refreshPermission(): CaptureGate.Permit {
        val next = gate.current()
        if (next.generation != permission.generation || next.notBefore != permission.notBefore || !next.allowed) {
            latest?.close()
            latest = null
            needsBoundary = next.notBefore != null
            nextReadAt = Long.MIN_VALUE
        }
        if (next.sourceGeneration != permission.sourceGeneration) {
            try {
                source?.close()
            } catch (failure: IOException) {
                onCloseFailure(failure)
            }
            source = null
            lastSourceSequence = null
            captureFailure = null
        }
        permission = next
        return next
    }

    @Synchronized
    fun acquire(intervalMillis: Long): Lease {
        require(intervalMillis > 0) { "采集间隔必须为正数" }
        val id = ++nextUser
        users[id] = intervalMillis * 1_000_000L
        nextReadAt = Long.MIN_VALUE
        return Lease(id)
    }

    inner class Lease internal constructor(private val id: Long) : Closeable {
        private var closed = false
        private var held: SharedFrame? = null

        private fun hold(frame: SharedFrame?): SharedFrame? {
            if (frame != null && held?.id == frame.id) return held
            val next = frame?.retain()
            held?.close()
            held = next
            return next
        }


        val captureFailure: IOException?
            get() = synchronized(this@SharedFrames) { this@SharedFrames.captureFailure }

        val captureSuspended: Boolean
            get() = synchronized(this@SharedFrames) { !refreshPermission().allowed }

        val captureGeneration: Long
            get() = synchronized(this@SharedFrames) { refreshPermission().generation }

        fun requestProbe() = gate.requestProbe()

        fun isCurrent(frame: SharedFrame): Boolean = synchronized(this@SharedFrames) {
            val current = refreshPermission()
            !closed && current.allowed && frame.generation == current.generation
        }

        /**
         * 强制读取画面；未读到或早于指定采集时间时返回空，不回退缓存。
         * 返回画面由本订阅持有，下次读取或关闭前有效；跨任务使用须 retain。
         */
        fun inputBoundary(notBefore: Instant? = null): SharedFrame? = synchronized(this@SharedFrames) {
            check(!closed) { "画面订阅已关闭" }
            if (!refreshPermission().allowed) return@synchronized hold(null)
            nextReadAt = nanoTime() + users.values.min()
            hold(readFrame()?.takeIf { notBefore == null || !it.capturedAt.isBefore(notBefore) })
        }

        /**
         * 借用本订阅持有的画面，下次读取或关闭订阅前有效；跨异步任务使用须 retain。
         */
        fun latest(): SharedFrame? = synchronized(this@SharedFrames) {
            check(!closed) { "画面订阅已关闭" }
            if (!refreshPermission().allowed) return@synchronized hold(null)
            val now = nanoTime()
            if (now < nextReadAt) return@synchronized hold(latest)
            nextReadAt = now + users.values.min()
            hold(readFrame() ?: latest)
        }

        override fun close() = synchronized(this@SharedFrames) {
            if (closed) return@synchronized
            closed = true
            held?.close()
            held = null
            users.remove(id)
            if (users.isEmpty()) {
                try {
                    source?.close()
                } catch (failure: IOException) {
                    onCloseFailure(failure)
                } finally {
                    source = null
                    latest?.close()
                    latest = null
                    lastSourceSequence = null
                    this@SharedFrames.captureFailure = null
                    nextReadAt = Long.MIN_VALUE
                }
            }
        }
    }

    private fun readFrame(): SharedFrame? {
        val before = refreshPermission()
        if (!before.allowed) return null
        val read = try {
            val active = source ?: openSource().also { source = it }
            active.read()
        } catch (failure: IOException) {
            latest?.close()
            latest = null
            captureFailure = failure
            return null
        } catch (failure: LinkageError) {
            latest?.close()
            latest = null
            captureFailure = IOException("画面采集组件不可用：${failure.message}", failure)
            return null
        }
        val after = refreshPermission()
        if (!after.allowed || before.generation != after.generation || before.sourceGeneration != after.sourceGeneration) {
            read?.close()
            return null
        }
        if (read == null) {
            gate.requestProbe()
            return null
        }
        if (after.notBefore != null) {
            if (read.capturedAt != null && read.capturedAt.isBefore(after.notBefore)) {
                read.close()
                return null
            }
            if (read.capturedAt == null && needsBoundary) {
                needsBoundary = false
                lastSourceSequence = read.sequence
                read.close()
                return null
            }
        }
        if (read.sequence != lastSourceSequence) {
            lastSourceSequence = read.sequence
            latest?.close()
            latest = SharedFrame(++sequence, read.capturedAt ?: clock.instant(), read.image, after.generation)
            captureFailure = null
            needsBoundary = false
            gate.frameReady(after.generation)
        } else read.close()
        return latest
    }

}

/**
 * 共享画面的独立像素及采集时间
 * @author 肖嘉威
 * @date 2026/11/10 00:24
 */
data class SharedFrame(val id: Long, val capturedAt: Instant, val image: FramePixels, val generation: Long = 0) :
    AutoCloseable {
    constructor(id: Long, capturedAt: Instant, image: BufferedImage) : this(
        id,
        capturedAt,
        FramePixels.fromImage(image)
    )

    fun retain() = copy(image = image.retain())
    override fun close() = image.close()
}

