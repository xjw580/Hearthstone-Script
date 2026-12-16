package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.getBoolean
import club.xiaojiawei.hs.automation.InteractionFrame
import club.xiaojiawei.hs.automation.InteractionFrameLease
import club.xiaojiawei.hs.automation.InteractionVisualSource
import club.xiaojiawei.hs.sdk.*
import java.time.Clock
import club.xiaojiawei.hs.automation.InteractionVisualService as SharedInteractionVisualService

/**
 * 向交互观察服务提供桌面采集和采色检测。
 * @author 肖嘉威
 * @date 2026/10/28 21:50
 */
class InteractionVisualService(
    onObservation: (VisualObservation, Long) -> Unit,
    internal val detector: InteractionDetection = InteractionVisualDetector(),
    internal val frames: SharedGameFrames = SharedGameFrames.shared,
    clock: Clock = Clock.systemUTC(),
    nanoTime: () -> Long = System::nanoTime,
) : AutoCloseable {
    private val service = SharedInteractionVisualService(
        onObservation = onObservation,
        detector = object : InteractionVisualSource<SharedFrame> {
            override val ruleRevision get() = detector.ruleRevision

            override fun prepareSource(snapshot: GameSnapshot, playerId: Int, key: InteractionKey) =
                detector.prepareSource(snapshot, playerId, key)

            override fun source(frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey) =
                detector.source(frame, snapshot, playerId, key).state

            override fun close() = detector.close()
        },
        acquireFrames = { interval ->
            val lease = frames.acquire(interval)
            object : InteractionFrameLease<SharedFrame> {
                override val captureFailure get() = lease.captureFailure

                override fun latest() = lease.latest()?.retain()?.let { frame ->
                    InteractionFrame(frame.id, frame.capturedAt, frame, frame::close)
                }

                override fun isCurrent(frame: InteractionFrame<SharedFrame>) = lease.isCurrent(frame.value)

                override fun close() = lease.close()
            }
        },
        clock = clock,
        nanoTime = nanoTime,
        logMeasurements = ConfigEnum.LOG_INTERACTION_BORDERS::getBoolean,
        onMeasurement = { key, state, frame ->
            log.debug { "视觉确认：来源观察，来源=${key.entityId}，操作=${key.kind}，帧=$frame，$state" }
        },
    )

    fun update(snapshot: GameSnapshot, playerId: Int?) = service.update(snapshot, playerId)

    fun latest() = service.latest()

    fun watch(entityId: Int, interaction: InteractionKindEnum) = service.watch(entityId, interaction)

    fun observe(keys: Set<InteractionKey>, enabled: () -> Boolean = { true }) = service.observe(keys, enabled)

    override fun close() = service.close()
}
