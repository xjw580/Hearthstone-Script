package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.ActionInputSequence
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.runtime.Observation
import club.xiaojiawei.hs.runtime.VisualEvidenceTracker
import club.xiaojiawei.hs.sdk.TargetObservation
import club.xiaojiawei.hs.sdk.TargetabilityEnum
import java.time.Duration
import java.time.Instant

typealias TargetFrameCheck = (frameId: Long, latestFrameId: () -> Long?) -> Boolean

/**
 * 根据目标数量和确认配置决定是否检查指向，并跟踪战吼随从的落位。
 */
class ActionTargetChecks(
    private val dispatch: DispatchContext,
    private val sequence: ActionInputSequence,
    configured: Boolean?,
) {
    val required = sequence.multipleTargets || configured == true && sequence.targetCount > 0
    private var beforePlacement: Observation? = null

    var placement: InteractionSlots.TargetPlacement? = null
        private set

    fun placed(before: Observation): InteractionSlots.TargetPlacement? {
        val play = dispatch.action() as? GameAction.PlayCard ?: return null
        if (!required || before.snapshot.entities[play.entityId]?.cardType != CardTypeEnum.MINION) return null
        beforePlacement = before
        checkPlacement()
        return InteractionSlots.TargetPlacement(play, before.snapshot, dispatch.decisionContext().playerId)
            .also { placement = it }
    }

    fun checkPlacement() {
        if (!sequence.multipleTargets) beforePlacement?.let { checkUncommittedMinion(dispatch, it) }
    }

    internal fun observe(
        before: Observation,
        sourceId: Int,
        targetId: Int,
        awaitingRelease: Boolean,
        checkHost: () -> Unit,
    ): GameSnapshot {
        if (!awaitingRelease) checkPlacement()
        sequence.requireAllowed(initial = false)
        checkHost()
        val current = dispatch.latestObservation().snapshot
        if (!awaitingRelease) sequence.checkTarget(before.snapshot, current, sourceId, targetId)
        return current
    }
}

/**
 * 判断目标证据是否允许点击或结束上一段指向。
 * @author 肖嘉威
 * @date 2026/11/29 20:03
 */
class TargetEvidence(
    private val actionId: String,
    private val sourceId: Int,
    private val targetId: Int,
    private val awaitingRelease: Boolean,
) {
    private var lastFrame: Long? = null

    val timeoutMessage: String
        get() = if (awaitingRelease) "未观察到上一次指向结束，停止发送后续目标" else "等待目标可指向超时"

    fun <R : Any> awaitChecked(
        targets: ActionTargetChecks,
        beforeInput: Observation,
        timeout: Duration,
        checkHost: () -> Unit,
        moveToDetectionArea: () -> Unit,
        alreadyMoved: Boolean = false,
        sample: (GameSnapshot, TargetFrameCheck) -> R?,
    ): R {
        return await(timeout, moveToDetectionArea, alreadyMoved) { prepareFrame ->
            val snapshot = targets.observe(beforeInput, sourceId, targetId, awaitingRelease, checkHost)
            sample(snapshot, prepareFrame)
        }
    }

    /**
     * 只使用停留区就位后的帧判断目标。
     * 物理移动耗时不占用目标检测时限。
     */
    fun <R : Any> await(
        timeout: Duration,
        moveToDetectionArea: () -> Unit,
        alreadyMoved: Boolean = false,
        sample: (TargetFrameCheck) -> R?,
    ): R {
        var deadline = System.nanoTime() + timeout.toNanos()
        var boundary: Long? = null
        val prepareFrame: TargetFrameCheck = { frameId, latestFrameId ->
            val previous = boundary
            if (previous == null) {
                val start = System.nanoTime()
                if (!alreadyMoved) moveToDetectionArea()
                deadline += System.nanoTime() - start
                boundary = maxOf(frameId, latestFrameId() ?: frameId)
                false
            } else frameId > previous
        }
        while (System.nanoTime() < deadline) {
            sample(prepareFrame)?.let { return it }
            if (System.nanoTime() < deadline) Thread.sleep(33)
        }
        throw ActionInputRejected(timeoutMessage)
    }

    fun accepts(observation: TargetObservation?, mapping: StateVersion, now: Instant = Instant.now()): Boolean {
        if (observation == null ||
            observation.interactionId != actionId || observation.sourceEntityId != sourceId ||
            observation.targetEntityId != targetId || observation.mappingVersion != mapping
        ) return false
        val age = Duration.between(observation.capturedAt, now)
        return acceptsFrame(observation.frameId, age, observation.targetability)
    }

    fun acceptsFrame(frameId: Long, age: Duration, targetability: TargetabilityEnum): Boolean {
        if (!VisualEvidenceTracker.isFresh(age) || frameId == lastFrame) return false
        lastFrame = frameId
        if (awaitingRelease) return targetability != TargetabilityEnum.ALLOWED
        return when (targetability) {
            TargetabilityEnum.ALLOWED -> true
            TargetabilityEnum.UNKNOWN -> false
            TargetabilityEnum.FORBIDDEN -> throw ActionInputRejected("目标所在位置不可指向")
        }
    }
}
