package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.vision.collectPixelRegions
import club.xiaojiawei.hs.app.service.DisplayVisualRegionService
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.automation.TargetFrameCheck
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ImageTemplateMatcherOpenCV
import club.xiaojiawei.hs.automation.ActionSources
import club.xiaojiawei.hs.automation.GameActionPlan
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.vision.capture.SharedFrames
import java.io.IOException
import java.time.Duration
import java.time.Instant

/**
 * 将共享视觉检测接入单次分阶段输入
 * @author 肖嘉威
 * @date 2026/10/28 21:50
 */
class OpenCvInteractionChecks(private val service: InteractionVisualService) : DesktopInteractionChecks {
    override fun prepare(dispatch: DispatchContext, options: InteractionOptions): InteractionCheckSession {
        val action = dispatch.action()
        val snapshot = dispatch.latestObservation().snapshot
        val playerId = dispatch.decisionContext().playerId
        val key = ActionSources.key(action) ?: throw UnsupportedOperationException("此动作不支持来源或目标可指向检查")
        val targetId = when (action) {
            is GameAction.PlayCard -> action.targetEntityId
            is GameAction.Attack -> action.targetId
            is GameAction.UsePower -> action.targetEntityId
            else -> null
        }
        val sourceEnabled =
            options.sourceReadiness != null && options.sourceReadiness != InputReadinessPolicyEnum.IGNORE
        val warnedRules = ActionSources.MissingBorderRules(dispatch.actionId()) { message ->
            log.warn(marker = actionLogMarker) { message }
        }
        if (sourceEnabled) try {
            service.detector.prepareSource(snapshot, playerId, key)
        } catch (failure: BorderRuleIncompleteException) {
            warnedRules.report("来源", failure)
        }
        val source = snapshot.entities[key.entityId]
        val deferIdentity = options.checkIdentity == true && ActionSources.obscuredArtwork(source)
        if (options.checkIdentity == true && !deferIdentity) service.detector.prepareIdentity(snapshot, playerId, key)
        val targetKind = if (options.checkTarget == true) when (action) {
            is GameAction.Attack -> TargetInteractionKindEnum.ATTACK
            is GameAction.UsePower -> TargetInteractionKindEnum.POWER
            is GameAction.PlayCard -> when (snapshot.entities[action.entityId]?.cardType) {
                CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL, CardTypeEnum.HERO -> TargetInteractionKindEnum.CARD
                CardTypeEnum.MINION -> TargetInteractionKindEnum.MINION_BATTLECRY
                else -> throw UnsupportedOperationException("此卡牌类型的目标可指向规则尚未标定")
            }

            else -> throw UnsupportedOperationException("此动作不支持目标可指向检查")
        } else null
        if (options.checkTarget == true) {
            if (targetId == null) throw IOException("此动作没有可检查的指向目标")
            try {
                service.detector.prepareTarget(snapshot, playerId, checkNotNull(targetKind), targetId)
            } catch (failure: BorderRuleIncompleteException) {
                warnedRules.report("目标", failure)
            }
            val target = snapshot.entities[targetId]
            if (targetKind == TargetInteractionKindEnum.MINION_BATTLECRY &&
                action is GameAction.PlayCard && target?.controllerId == playerId && target.zone == ZoneEnum.HAND
            ) {
                try {
                    service.detector.prepareTarget(
                        snapshot, playerId, targetKind, targetId, TargetPlacement(action, snapshot, playerId)
                    )
                } catch (failure: BorderRuleIncompleteException) {
                    warnedRules.report("目标", failure)
                }
            }
        }
        val lease = service.frames.acquire(33)
        return Session(
            dispatch, key, targetId, targetKind, lease, deferIdentity, source?.zone == ZoneEnum.HAND, warnedRules, snapshot,
        )
    }

    private inner class Session(
        private val dispatch: DispatchContext,
        private val key: InteractionKey,
        private var targetId: Int?,
        private val targetKind: TargetInteractionKindEnum?,
        private val lease: SharedFrames.Lease,
        private var deferIdentity: Boolean,
        private val handSource: Boolean,
        private val warnedRules: ActionSources.MissingBorderRules,
        private val before: GameSnapshot,
    ) : InteractionCheckSession {
        private val playerId = dispatch.decisionContext().playerId
        private val results = VisualConfirmationLog(ConfigEnum.LOG_INTERACTION_BORDERS, actionLogMarker)
        private val artworkResults = VisualConfirmationLog(ConfigEnum.LOG_CARD_ARTWORK, actionLogMarker)
        private val actionDescription = "actionId=${dispatch.actionId()}，来源=${key.entityId}"
        private var baselineSnapshot: GameSnapshot? = null
        private var pointerClearedAt: Instant? = null
        private var pointerClearedAfter = -1L
        private var pointedAfter = -1L
        private var hasPointed = false
        private var placement: TargetPlacement? = null
        private var cancelledAfter: Long? = null
        private var closed = false
        private var checkedRevision = service.detector.ruleRevision

        private fun refreshRules() {
            if (checkedRevision != service.detector.ruleRevision) {
                sourceResult = null
                targetResult = null
                warnedRules.clear()
                checkedRevision = service.detector.ruleRevision
            }
        }

        override var captureFailed = false
            private set
        private var sourceResult: SourceCheck? = null
        private var targetResult: TargetCheck? = null
        private var cancelledResult: Pair<Long, Boolean>? = null
        private val baselineMatchers = mutableListOf<Pair<PixelRect, ImageTemplateMatcherOpenCV.Matcher>>()
        private var captureGeneration = lease.captureGeneration

        private fun readFrame(boundary: Boolean = false): SharedFrame? {
            val generation = lease.captureGeneration
            if (generation != captureGeneration) {
                captureGeneration = generation
                sourceResult = null
                targetResult = null
                cancelledResult = null
                baselineMatchers.forEach { it.second.close() }
                baselineMatchers.clear()
            }
            val frame = if (boundary) lease.inputBoundary() else lease.latest()
            captureFailed = lease.captureFailure != null || frame == null && !lease.captureSuspended
            return frame
        }

        override fun sourcePointerCleared() {
            check(!closed && !hasPointed) { "指向之后不能重新准备来源画面" }
            pointerClearedAt = Instant.now()
            sourceResult = null
            cancelledResult = null
            baselineMatchers.forEach { it.second.close() }
            baselineMatchers.clear()
            pointerClearedAfter = readFrame(true)?.id ?: -1L
        }

        override fun prepareBaseline(snapshot: GameSnapshot): Boolean {
            check(!closed) { "交互检查已关闭" }
            return try {
                val frame = readFrame() ?: return false
                if (!usableSourceFrame(frame)) return false
                if (baselineMatchers.isNotEmpty()) return true
                captureBaseline(frame, snapshot)
            } catch (failure: Exception) {
                baselineMatchers.forEach { it.second.close() }
                baselineMatchers.clear()
                log.warn(marker = actionLogMarker) { "未取得取消恢复对照：actionId=${dispatch.actionId()}，原因=${failure.message}" }
                false
            }
        }

        private fun usableSourceFrame(frame: SharedFrame): Boolean {
            if (!handSource && pointerClearedAt == null) return true
            val movedAt = pointerClearedAt ?: return false
            return frame.id > pointerClearedAfter && !frame.capturedAt.isBefore(movedAt)
        }

        /**
         * 为当前检测取得一次有效画面；这里只等待采集，不重复判断来源是否可操作。
         */
        private fun currentSourceFrame(clearPointer: () -> Boolean): SharedFrame? {
            var captureWait = GameFrameWait()
            while (true) {
                dispatch.decisionContext().cancellation.throwIfCancelled()
                dispatch.validateBeforeSend().ifPresent { throw ConfirmationRejected(it) }
                val frame = readFrame()
                if (lease.captureFailure != null) return null
                if (frame != null && lease.isCurrent(frame)) {
                    if (clearPointer()) {
                        sourcePointerCleared()
                        captureWait = GameFrameWait()
                    } else if (usableSourceFrame(frame)) return frame
                }
                if (captureWait.expired(lease)) return null
                Thread.sleep(10)
            }
        }

        private fun captureBaseline(frame: SharedFrame, snapshot: GameSnapshot): Boolean {
            if (hasPointed) return false
            val source = service.detector.cancellationBounds(frame, snapshot, playerId, key)
                ?: return false
            val targetId = targetId
            val target = if (targetKind != null && targetId != null)
                service.detector.bounds(frame, snapshot, playerId, targetId, targetKind) ?: return false
            else null
            val rects = listOfNotNull(source, target)
            baselineMatchers.forEach { it.second.close() }
            baselineMatchers.clear()
            baselineSnapshot = snapshot
            rects.forEach { rect ->
                baselineMatchers += rect to ImageTemplateMatcherOpenCV.prepare(frame.image, rect).getOrThrow()
            }
            return true
        }

        override fun source(snapshot: GameSnapshot, clearPointer: () -> Boolean): SourceCheck {
            return checkSource(snapshot, clearPointer).also {
                val result = if (it.skipped) "跳过" else it.state.readiness.toString()
                results.report("来源就绪，$actionDescription", "结果=$result，${it.state.reason}", it.frameId)
            }
        }

        private fun checkSource(snapshot: GameSnapshot, clearPointer: () -> Boolean): SourceCheck {
            check(!closed) { "交互检查已关闭" }
            refreshRules()
            ActionSources.optionalBorderCheck({ failure ->
                warnedRules.report("来源", failure)
                return SourceCheck(
                    InteractionState(ReadinessEnum.UNKNOWN, reason = failure.message.orEmpty()),
                    null, null, snapshot.version, skipped = true
                )
            }) {
                service.detector.prepareSource(snapshot, playerId, key)
            }
            val frame = currentSourceFrame(clearPointer) ?: return SourceCheck(
                InteractionState(ReadinessEnum.UNKNOWN, reason = "尚未取得来源位置的当前画面"), null, null, null
            )
            sourceResult?.takeIf { it.frameId == frame.id && it.mappingVersion == snapshot.version }?.let { return it }
            return service.detector.source(frame, snapshot, playerId, key).also { sourceResult = it }
        }

        override fun identity(snapshot: GameSnapshot, clearPointer: () -> Boolean): Boolean {
            check(!closed) { "交互检查已关闭" }
            if (deferIdentity) {
                service.detector.prepareIdentity(snapshot, playerId, key)
                deferIdentity = false
            }
            val frame = currentSourceFrame(clearPointer)
            val matched = frame?.let { service.detector.identity(it, snapshot, playerId, key) }
            artworkResults.report(
                "来源身份，$actionDescription",
                matched?.let { "原画匹配=$it" } ?: "尚无有效画面",
                frame?.id)
            return matched == true
        }

        override fun pointed() {
            check(!closed) { "交互检查已关闭" }
            targetResult = null
            pointedAfter = readFrame(true)?.id ?: readFrame()?.id ?: pointedAfter
            hasPointed = true
        }

        override fun nextTarget(targetEntityId: Int, snapshot: GameSnapshot) {
            check(!closed) { "交互检查已关闭" }
            try {
                service.detector.prepareTarget(snapshot, playerId, checkNotNull(targetKind), targetEntityId, placement)
            } catch (failure: BorderRuleIncompleteException) {
                warnedRules.report("目标", failure)
            }
            targetId = targetEntityId
            pointed()
        }

        override fun placed(placement: TargetPlacement) {
            check(!closed) { "交互检查已关闭" }
            check(targetKind == TargetInteractionKindEnum.MINION_BATTLECRY && placement.sourceEntityId == key.entityId)
            this.placement = placement
            targetResult = null
        }

        override fun target(snapshot: GameSnapshot, prepareFrame: TargetFrameCheck): TargetCheck? {
            return checkTarget(snapshot, prepareFrame).also {
                val result = when {
                    it == null -> "尚无可用目标证据"
                    it.skipped -> "跳过"
                    else -> it.observation.targetability.toString()
                }
                results.report(
                    "目标可指向，$actionDescription，目标=$targetId",
                    result,
                    it?.observation?.frameId?.takeIf { id -> id >= 0 })
            }
        }

        private fun checkTarget(snapshot: GameSnapshot, prepareFrame: TargetFrameCheck): TargetCheck? {
            check(!closed) { "交互检查已关闭" }
            refreshRules()
            val targetId = targetId
            if (targetKind == null || targetId == null) return null
            if (targetKind == TargetInteractionKindEnum.MINION_BATTLECRY && placement == null) return null
            ActionSources.optionalBorderCheck({ failure ->
                warnedRules.report("目标", failure)
                return TargetCheck(
                    TargetObservation(
                        dispatch.actionId(), key.entityId, targetId, -1,
                        Instant.now(), snapshot.version, TargetabilityEnum.UNKNOWN
                    ), skipped = true
                )
            }) {
                service.detector.prepareTarget(snapshot, playerId, targetKind, targetId, placement)
            }
            val frame = readFrame() ?: return null
            val age = Duration.between(frame.capturedAt, Instant.now())
            if (!VisualEvidenceTracker.isFresh(age)) {
                captureFailed = true
                return null
            }
            if (lease.captureFailure != null || !lease.isCurrent(frame)) return null
            val ready = prepareFrame(frame.id) {
                pointed()
                pointedAfter
            }
            if (!ready) return null
            if (!hasPointed || frame.id <= pointedAfter) return null
            targetResult?.takeIf {
                it.observation.frameId == frame.id && it.observation.mappingVersion == snapshot.version
            }?.let { return it }
            val raised = GameActionPlan.targeting(
                dispatch.action(), before, playerId, targetId, touch = false, current = snapshot,
            )?.raised.orEmpty()
            return service.detector.target(
                frame,
                snapshot,
                playerId,
                dispatch.actionId(),
                key.entityId,
                targetId,
                targetKind,
                placement,
                raised,
            ).also { targetResult = it }
        }

        override fun cancelled(snapshot: GameSnapshot): Boolean {
            check(!closed) { "交互检查已关闭" }
            val boundary = cancelledAfter ?: return false
            if (baselineMatchers.isEmpty()) return false
            val frame = readFrame() ?: return false
            val age = Duration.between(frame.capturedAt, Instant.now())
            if (!VisualEvidenceTracker.isFresh(age)) {
                captureFailed = true
                return false
            }
            if (frame.id <= boundary) return false
            val before = baselineSnapshot ?: return false
            if (listOfNotNull(key.entityId, targetId).any { id ->
                    val expected = before.entities[id]
                    val current = snapshot.entities[id]
                    expected == null || current == null || expected.cardId != current.cardId ||
                            expected.controllerId != current.controllerId || expected.zone != current.zone ||
                            expected.zonePosition != current.zonePosition
                }) return false
            cancelledResult?.takeIf { it.first == frame.id }?.let { return it.second }
            return DisplayVisualRegionService.reporter.collectPixelRegions(frame.image.width, frame.image.height) { record ->
                baselineMatchers.all { (rect, matcher) ->
                    matcher.detect(frame.image, rect, 0.97, record).getOrThrow().matched
                }
            }.also { cancelledResult = frame.id to it }
        }

        override fun cancelling() {
            check(!closed) { "交互检查已关闭" }
            cancelledResult = null
            cancelledAfter = readFrame()?.id ?: pointedAfter
        }

        override fun close() {
            if (closed) return
            closed = true
            baselineMatchers.forEach { it.second.close() }
            baselineMatchers.clear()
            lease.close()
        }
    }
}
