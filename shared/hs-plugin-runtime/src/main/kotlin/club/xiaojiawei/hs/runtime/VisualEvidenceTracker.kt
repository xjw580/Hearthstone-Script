package club.xiaojiawei.hs.runtime

import java.time.Duration

/**
 * 区分瞬时出现证据与页面稳定状态
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
class VisualEvidenceTracker(
    private val stable: Boolean,
    baselineSequence: Long,
    baselineMatched: Boolean,
    private val disappearance: Boolean = false,
    private val report: ((String, Long) -> Unit)? = null,
) {
    private var previousSequence = baselineSequence
    private var canAppear = !baselineMatched
    private var consecutive = 0
    private var firstMatchAt = 0L
    private var confirmed = false

    fun observe(sequence: Long, matched: Boolean, nowNanos: Long): Boolean {
        if (sequence <= previousSequence) return confirmed
        previousSequence = sequence
        if (!confirmed) update(matched, nowNanos)
        report?.invoke("画面匹配=$matched，结果确认=$confirmed", sequence)
        return confirmed
    }

    fun inspect(sequence: Long, matches: () -> Boolean, isCurrent: () -> Boolean): Boolean {
        val matched = matches()
        if (!isCurrent()) {
            report?.invoke("画面已失效", sequence)
            return false
        }
        return observe(sequence, matched, System.nanoTime())
    }

    private fun update(matched: Boolean, nowNanos: Long) {
        if (disappearance) {
            confirmed = !matched
        } else if (!matched) {
            canAppear = true
            consecutive = 0
        } else if (!stable) {
            confirmed = canAppear
        } else {
            if (consecutive++ == 0) firstMatchAt = nowNanos
            confirmed = consecutive >= 3 && nowNanos - firstMatchAt >= 200_000_000L
        }
    }

    companion object {
        val maxFrameAge: Duration = Duration.ofMillis(200)

        fun isFresh(age: Duration): Boolean = !age.isNegative && age <= maxFrameAge

        fun isFresh(ageMillis: Long): Boolean = isFresh(Duration.ofMillis(ageMillis))
    }
}

/**
 * 在输入边界之后验证同一采集会话的新帧。
 */
class VisualFrameSequence<Time : Comparable<Time>>(
    private val stable: Boolean,
    baselineSequence: Long?,
    baselineMatched: Boolean,
    private val disappearance: Boolean = false,
    private val report: ((String, Long) -> Unit)? = null,
) {
    private var hasBaseline = baselineSequence != null
    private var baselineMatch = baselineMatched
    private var previous = baselineSequence ?: -1L
    private var tracker = tracker()
    private var completedAt: Time? = null
    val hasInput: Boolean get() = completedAt != null
    var waitingForBoundary = false
        private set

    private fun tracker() = VisualEvidenceTracker(stable, previous, baselineMatch, disappearance, report)

    fun resetCapture() {
        previous = -1L
        hasBaseline = false
        baselineMatch = true
        tracker = tracker()
        waitingForBoundary = hasInput
    }

    fun inputCompleted(time: Time) {
        completedAt = time
        waitingForBoundary = true
    }

    fun boundary(sequence: Long, time: Time) {
        if (time < checkNotNull(completedAt) || sequence <= previous) return
        previous = sequence
        completedAt = time
        tracker = tracker()
        waitingForBoundary = false
    }

    fun observe(sequence: Long, time: Time, matches: () -> Boolean, isCurrent: () -> Boolean): Boolean {
        if (waitingForBoundary) {
            boundary(sequence, time)
            return false
        }
        if (sequence <= previous || completedAt?.let { time <= it } == true) return false
        if (!hasBaseline && !stable) {
            val matched = matches()
            if (!isCurrent()) return false
            previous = sequence
            hasBaseline = true
            baselineMatch = matched
            tracker = tracker()
            report?.invoke("基准画面匹配=$baselineMatch", sequence)
            return false
        }
        previous = sequence
        return tracker.inspect(sequence, matches, isCurrent)
    }

    fun current(sequence: Long, ageMillis: Long, matches: () -> Boolean, isCurrent: () -> Boolean): Boolean? =
        current(sequence, Duration.ofMillis(ageMillis), matches, isCurrent)

    fun current(sequence: Long, age: Duration, matches: () -> Boolean, isCurrent: () -> Boolean): Boolean? {
        if (!VisualEvidenceTracker.isFresh(age)) {
            report?.invoke("画面已过期", sequence)
            return null
        }
        val matched = matches()
        if (!isCurrent()) {
            report?.invoke("画面已失效", sequence)
            return null
        }
        report?.invoke("当前画面匹配=$matched", sequence)
        return matched
    }

    companion object {
        fun <Frame : Any> baseline(
            checkCancelled: () -> Unit,
            latest: () -> Frame?,
            stopWaiting: () -> Boolean = { false },
        ): Frame? {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (true) {
                checkCancelled()
                val frame = latest()
                if (stopWaiting() || System.nanoTime() >= deadline || frame != null) return frame
                Thread.sleep(25)
            }
        }
    }
}
