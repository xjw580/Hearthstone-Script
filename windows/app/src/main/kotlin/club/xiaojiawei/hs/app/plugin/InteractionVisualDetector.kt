package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.service.DisplayVisualRegionService
import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.app.utils.BattlefieldDetector
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.automation.InteractionSlots
import club.xiaojiawei.hs.automation.ActionSources
import club.xiaojiawei.hs.automation.ActionLayoutProjection
import club.xiaojiawei.hs.automation.TurnReadiness
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.HandPoseEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.HandSampleEnum
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.vision.BorderCoverage
import club.xiaojiawei.hs.vision.features.SiftMatching.ArtworkRegion
import java.io.IOException

/**
 * 依据日志槽位与模型投影采色，按需确认来源身份
 * @author 肖嘉威
 * @date 2026/10/28 21:35
 */
class InteractionVisualDetector(
    private val rules: BorderRules = BorderRules.shared,
    private val templates: ConfirmationTemplates = ConfirmationTemplates.shared,
) : InteractionDetection {
    override val ruleRevision get() = rules.revision
    private val profiles =
        mutableMapOf<Triple<BorderObjectTypeEnum, TargetBorderShapeEnum, BorderVisualStateEnum>, BorderProfile>()
    private val targetProfiles =
        mutableMapOf<Triple<TargetBorderShapeEnum, HandBorderKey?, BorderVisualStateEnum>, BorderProfile>()
    private val identityGeometries =
        mutableMapOf<Pair<BorderObjectTypeEnum, TargetBorderShapeEnum>, BorderObjectGeometry>()
    private val handProfiles = mutableMapOf<HandBorderKey, BorderProfile>()
    private val handGeometries = mutableMapOf<HandBorderKey, BorderObjectGeometry>()
    private var rulesRevision = -1L
    private var frameId: Long? = null
    private var prepared: BattlefieldDetector.ArtworkFrame? = null
    private var framePreparer: BattlefieldDetector.ArtworkFramePreparer? = null
    private val slots = InteractionSlots()
    private val artworkMatcher = BattlefieldDetector.ArtworkMatcher()

    @Synchronized
    override fun readySource(frame: SharedFrame, request: TurnReadiness.Request): String? = request.match(
        source = { key -> source(frame, request.snapshot, request.player, key).state.readiness == ReadinessEnum.READY },
        opponentTurn = { templates.matches(VisualTarget(ConfirmationOperationEnum.END_TURN), frame) },
        locator = { DesktopGameLayout.locator(frame.image.width, frame.image.height, VisualLayoutEnum.LARGE_SCREEN) },
        itemReady = { item, shape ->
            val type = BorderObjectTypeEnum.FRIENDLY_MINION
            val band = rules.sampleBand(type, item, frame.viewport())
            val colors = profile(type, shape, BorderVisualStateEnum.NORMAL).colors
            band != null && BorderSignalEnum.READY in BorderColorDetector.signalsAtPixels(frame.image, band, colors)
        },
    )

    @Synchronized
    override fun prepareSource(snapshot: GameSnapshot, playerId: Int, key: InteractionKey) {
        val entity = snapshot.entities[key.entityId] ?: throw IOException("来源实体已不存在")
        preparePosition(snapshot, playerId, entity, null)
        sourceProfile(snapshot, playerId, entity, sourceType(snapshot, playerId, entity, key.kind)) ?: return
    }

    @Synchronized
    override fun prepareTarget(
        snapshot: GameSnapshot, playerId: Int, kind: TargetInteractionKindEnum, targetId: Int,
        placement: TargetPlacement?
    ) {
        val entity = InteractionSlots.targetEntity(snapshot, targetId)
        preparePosition(snapshot, playerId, entity, placement)
        targetProfile(snapshot, playerId, kind, entity, placement)
    }

    @Synchronized
    override fun prepareCancellation(snapshot: GameSnapshot, playerId: Int, key: InteractionKey) {
        val entity = snapshot.entities[key.entityId] ?: throw IOException("来源实体已不存在")
        sourceType(snapshot, playerId, entity, key.kind)
        preparePosition(snapshot, playerId, entity, null)
    }

    @Synchronized
    override fun cancellationBounds(
        frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey
    ): PixelRect? {
        val entity = snapshot.entities[key.entityId] ?: return null
        sourceType(snapshot, playerId, entity, key.kind)
        return locate(
            frame,
            snapshot,
            playerId,
            entity,
            BorderObjectGeometry(null)
        )?.rect
    }

    @Synchronized
    override fun source(frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey): SourceCheck {
        val entity = snapshot.entities[key.entityId]
            ?: return unknown(frame, snapshot, "来源实体已不存在")
        if (entity.controllerId != playerId ||
            key.kind == InteractionKindEnum.PLAY_CARD && entity.zone != ZoneEnum.HAND ||
            key.kind != InteractionKindEnum.PLAY_CARD && entity.zone != ZoneEnum.PLAY
        ) return unknown(frame, snapshot, "来源位置或控制者已经改变")
        val type = sourceType(snapshot, playerId, entity, key.kind)
        val profile = sourceProfile(snapshot, playerId, entity, type)
            ?: return unknown(frame, snapshot, "手牌日志位置未确定")
        val location = locate(
            frame, snapshot, playerId, entity, BorderObjectGeometry(null), handSample = HandSampleEnum.SOURCE,
        ) ?: return unknown(frame, snapshot, "来源检测位置未确定或超出画面范围")
        val band = location.projected?.let { rules.sampleBand(type, it, frame.viewport(), visualState(entity)) }
            ?: return unknown(frame, snapshot, "来源没有可见的采样边段")
        val signals = BorderColorDetector.signalsAtPixels(frame.image, band, profile.colors)
        val state = BorderColorDetector.source(signals, profile)
        return SourceCheck(state, frame.id, frame.capturedAt, snapshot.version)
    }

    @Synchronized
    override fun target(
        frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, interactionId: String,
        sourceId: Int, targetId: Int, kind: TargetInteractionKindEnum, placement: TargetPlacement?,
        raisedTargets: Set<Int>,
    ): TargetCheck {
        val entity = snapshot.entities[targetId]
        val profile = entity?.let { targetProfile(snapshot, playerId, kind, it, placement) }
        val band = entity?.let {
            val target = locate(
                frame, snapshot, playerId, it, BorderObjectGeometry(null), placement, HandSampleEnum.TARGET, raisedTargets,
            )?.projected ?: return@let null
            rules.sampleBand(BorderObjectTypeEnum.TARGET, target, frame.viewport(), visualState(it))
        }
        val value = if (profile == null || band == null) TargetabilityEnum.UNKNOWN
        else {
            val coverage = BorderColorDetector.coverage(frame.image, band, profile.colors)
            val result = BorderColorDetector.target(BorderCoverage.signals(coverage, profile.colors))
//            if (result != TargetabilityEnum.ALLOWED) {
//                log.debug(marker = actionLogMarker) {
//                    "目标采样，actionId=$interactionId，目标=$targetId，帧=${frame.id}，判定=$result，" +
//                            "形态=${shape(entity, playerId)}，状态=${visualState(entity)}，" +
//                            "冰冻=${entity.isFrozen}，覆盖率=$coverage"
//                }
//            }
            result
        }
        return TargetCheck(
            TargetObservation(
                interactionId, sourceId, targetId, frame.id,
                frame.capturedAt, snapshot.version, value
            )
        )
    }

    @Synchronized
    override fun bounds(
        frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, entityId: Int,
        kind: TargetInteractionKindEnum, placement: TargetPlacement?
    ): PixelRect? {
        val entity = snapshot.entities[entityId] ?: return null
        targetProfile(snapshot, playerId, kind, entity, placement)
        return locate(frame, snapshot, playerId, entity, BorderObjectGeometry(null), placement)?.rect
    }

    @Synchronized
    override fun prepareIdentity(snapshot: GameSnapshot, playerId: Int, key: InteractionKey) {
        val entity = snapshot.entities[key.entityId] ?: throw IOException("来源实体已不存在")
        objectGeometry(snapshot, playerId, entity, sourceType(snapshot, playerId, entity, key.kind))
        preparePosition(snapshot, playerId, entity, null)
        templates.withArtwork(entity.cardId.ifEmpty { throw IOException("来源卡牌身份未知") }) {}
    }

    @Synchronized
    override fun identity(frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey): Boolean {
        val entity = snapshot.entities[key.entityId] ?: return false
        val geometry = objectGeometry(snapshot, playerId, entity, sourceType(snapshot, playerId, entity, key.kind))
        val location = locate(frame, snapshot, playerId, entity, geometry) ?: return false
        val projected = location.projected ?: return false
        val mesh = projected.artwork ?: return false
        if (entity.zone == ZoneEnum.HAND && projected.handVisibility == null) return false
        val region = ArtworkRegion(mesh, location.artworkRegion, projected.handVisibility)
        val cardId = entity.cardId.ifEmpty { return false }
        prepareFrame(frame)
        val artworkFrame = checkNotNull(prepared)
        val match = templates.withArtwork(cardId) {
            artworkMatcher.matches(artworkFrame, region, frame.image.width, frame.image.height, it)
        }
        DisplayVisualRegionService.reporter?.replace(
            frame.image.width,
            frame.image.height,
            listOf(region.bounds)
        )
        return match.matched
    }

    private fun SharedFrame.viewport() = PixelRect(0, 0, image.width, image.height)

    private fun locate(
        frame: SharedFrame, snapshot: GameSnapshot, playerId: Int,
        entity: EntitySnapshot, geometry: BorderObjectGeometry, placement: TargetPlacement? = null,
        handSample: HandSampleEnum? = null,
        raisedTargets: Set<Int> = emptySet(),
    ): Located? {
        if (isBattlegrounds(snapshot) && snapshot.battlegrounds(playerId).phase != BattlegroundsView.PhaseEnum.RECRUIT) return null
        val content = CoordinateTransform.viewport(frame.image.width, frame.image.height)
        val slot = slots.location(snapshot, playerId, entity, placement)
        val locator = DesktopGameLayout.locator(frame.image.width, frame.image.height, VisualLayoutEnum.LARGE_SCREEN)
            ?: return null
        val layout = ActionLayoutProjection(locator, playerId, HandPoseEnum.DESKTOP, handSample, raisedTargets)
        val projected = if (slot == null) layout.tavernButton(snapshot, entity)
        else layout.entity(snapshot, entity, slot, placement?.sourceEntityId)
        val objectBounds = if (slot is ActionSlots.CardSlot) projected?.visibleBounds
        else projected?.visibleBounds ?: projected?.hitBounds
        if (objectBounds == null) return null

        val sampleBounds = if (entity.zone == ZoneEnum.HAND) projected?.handSamplingBounds else objectBounds
        val artwork = geometry.artworkRegion?.let { it.pixels(content, sampleBounds, locator) ?: return null }
        val viewport = frame.viewport()
        if (!viewport.contains(objectBounds) || artwork != null && !viewport.contains(artwork)) return null
        return Located(objectBounds, projected, artwork)
    }

    private fun prepareFrame(frame: SharedFrame) {
        if (frameId != frame.id) {
            prepared?.close()
            val preparer = framePreparer ?: BattlefieldDetector.ArtworkFramePreparer().also { framePreparer = it }
            prepared = preparer.prepare(frame.image)
            frameId = frame.id
        }
    }

    private fun preparePosition(
        snapshot: GameSnapshot,
        playerId: Int,
        entity: EntitySnapshot,
        placement: TargetPlacement?
    ) {
        InteractionSlots.requirePosition(entity) {
            if (entity.zone == ZoneEnum.HAND) handKey(snapshot, playerId, entity, placement) != null
            else slots.board(snapshot, playerId, entity, placement) != null
        }
    }

    internal fun shape(entity: EntitySnapshot, playerId: Int) = ActionSources.shape(entity, playerId)

    internal fun handKey(
        snapshot: GameSnapshot, playerId: Int, entity: EntitySnapshot, placement: TargetPlacement? = null
    ): HandBorderKey? = slots.hand(snapshot, playerId, entity, placement)?.let { HandBorderKey(it.count, it.index + 1) }

    private fun battlegroundsObjectType(
        snapshot: GameSnapshot,
        playerId: Int,
        entity: EntitySnapshot
    ): BorderObjectTypeEnum {
        val view = snapshot.battlegrounds(playerId)
        if (view.phase != BattlegroundsView.PhaseEnum.RECRUIT) throw IOException("当前不是酒馆招募阶段")
        return when {
            view.hand.any { it.id == entity.id } -> BorderObjectTypeEnum.HAND_CARD
            view.minions.any { it.id == entity.id } -> BorderObjectTypeEnum.FRIENDLY_MINION
            view.hero?.id == entity.id -> BorderObjectTypeEnum.HERO
            view.shop.any { it.id == entity.id } -> when (entity.cardType) {
                CardTypeEnum.MINION -> BorderObjectTypeEnum.FRIENDLY_MINION
                CardTypeEnum.BATTLEGROUND_SPELL -> BorderObjectTypeEnum.BATTLEGROUNDS_SHOP_SPELL
                else -> throw UnsupportedOperationException("此酒馆商品不支持目标边框定位")
            }

            else -> throw UnsupportedOperationException("此实体不属于酒馆手牌、阵容、我方英雄或当前商店")
        }
    }

    private fun sourceType(
        snapshot: GameSnapshot,
        playerId: Int,
        entity: EntitySnapshot,
        kind: InteractionKindEnum,
    ): BorderObjectTypeEnum = BorderObjectTypeEnum.valueOf(ActionSources.border(snapshot, playerId, entity, kind).name)

    private fun isBattlegrounds(snapshot: GameSnapshot) = snapshot.gameType == "GT_BATTLEGROUNDS"

    private fun sourceProfile(
        snapshot: GameSnapshot, playerId: Int, entity: EntitySnapshot, type: BorderObjectTypeEnum
    ): BorderProfile? {
        if (!type.isHand) return profile(type, shape(entity, playerId), visualState(entity))
        val key = handKey(snapshot, playerId, entity) ?: return null
        invalidateRules()
        return handProfiles.getOrPut(key) { rules.loadHand(BorderObjectTypeEnum.HAND_CARD, key) }
    }

    private fun objectGeometry(
        snapshot: GameSnapshot, playerId: Int, entity: EntitySnapshot, type: BorderObjectTypeEnum,
        placement: TargetPlacement? = null
    ): BorderObjectGeometry {
        if (!type.isHand) return identityGeometry(type, shape(entity, playerId))
        val key = handKey(snapshot, playerId, entity, placement) ?: throw IOException("手牌日志位置未确定")
        invalidateRules()
        return handGeometries.getOrPut(key) { rules.loadHandObjectGeometry(BorderObjectTypeEnum.HAND_CARD, key) }
    }

    private fun targetProfile(
        snapshot: GameSnapshot, playerId: Int, kind: TargetInteractionKindEnum, entity: EntitySnapshot,
        placement: TargetPlacement? = null
    ): BorderProfile {
        if (isBattlegrounds(snapshot) && kind == TargetInteractionKindEnum.ATTACK)
            throw UnsupportedOperationException("酒馆不支持主动攻击目标检测")
        val shape = shape(entity, playerId)
        val hand = if (shape == TargetBorderShapeEnum.HAND_CARD) handKey(snapshot, playerId, entity, placement)
            ?: throw IOException("目标手牌顺序未确定") else null
        invalidateRules()
        val state = visualState(entity)
        return targetProfiles.getOrPut(Triple(shape, hand, state)) {
            rules.loadTarget(BorderObjectTypeEnum.TARGET, shape, hand, state)
        }
    }

    internal fun visualState(entity: EntitySnapshot) = ActionSources.visualState(entity)

    private fun profile(
        type: BorderObjectTypeEnum,
        shape: TargetBorderShapeEnum,
        state: BorderVisualStateEnum
    ): BorderProfile {
        invalidateRules()
        return profiles.getOrPut(Triple(type, shape, state)) { rules.load(type, shape, state) }
    }

    private fun identityGeometry(type: BorderObjectTypeEnum, shape: TargetBorderShapeEnum): BorderObjectGeometry {
        invalidateRules()
        return identityGeometries.getOrPut(type to shape) { rules.loadObjectGeometry(type, shape) }
    }

    private fun invalidateRules() {
        if (rules.revision != rulesRevision) {
            profiles.clear()
            targetProfiles.clear()
            identityGeometries.clear()
            handProfiles.clear()
            handGeometries.clear()
            rulesRevision = rules.revision
        }
    }

    private fun unknown(frame: SharedFrame, snapshot: GameSnapshot, reason: String) =
        SourceCheck(
            InteractionState(ReadinessEnum.UNKNOWN, reason = reason),
            frame.id,
            frame.capturedAt,
            snapshot.version
        )

    @Synchronized
    override fun close() {
        artworkMatcher.close()
        prepared?.close()
        prepared = null
        framePreparer?.close()
        framePreparer = null
        frameId = null
        profiles.clear()
        targetProfiles.clear()
        identityGeometries.clear()
        handProfiles.clear()
        handGeometries.clear()
        slots.clear()
    }

    private data class Located(
        val rect: PixelRect, val projected: GameLayoutLocator.Located?,
        val artworkRegion: PixelRect?,
    )
}

/**
 * 视觉对象定位与交互状态检测端口
 * @author 肖嘉威
 * @date 2026/10/28 21:35
 */
interface InteractionDetection : AutoCloseable {
    fun readySource(frame: SharedFrame, request: TurnReadiness.Request): String?
    val ruleRevision: Long get() = 0
    fun prepareSource(snapshot: GameSnapshot, playerId: Int, key: InteractionKey)
    fun prepareTarget(
        snapshot: GameSnapshot, playerId: Int, kind: TargetInteractionKindEnum, targetId: Int,
        placement: TargetPlacement? = null
    )

    fun prepareIdentity(snapshot: GameSnapshot, playerId: Int, key: InteractionKey) {}
    fun identity(frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey): Boolean = false

    fun prepareCancellation(snapshot: GameSnapshot, playerId: Int, key: InteractionKey)
    fun cancellationBounds(frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey): PixelRect?
    fun source(frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, key: InteractionKey): SourceCheck
    fun target(
        frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, interactionId: String,
        sourceId: Int, targetId: Int, kind: TargetInteractionKindEnum, placement: TargetPlacement? = null,
        raisedTargets: Set<Int> = emptySet(),
    ): TargetCheck

    fun bounds(
        frame: SharedFrame, snapshot: GameSnapshot, playerId: Int, entityId: Int,
        kind: TargetInteractionKindEnum, placement: TargetPlacement? = null
    ): PixelRect?
}
