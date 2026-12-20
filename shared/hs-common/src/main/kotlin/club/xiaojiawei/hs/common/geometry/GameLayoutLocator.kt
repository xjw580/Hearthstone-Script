package club.xiaojiawei.hs.common.geometry

import com.fasterxml.jackson.databind.JsonNode
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 根据生成的布局资源和当前画面状态定位控件与卡牌。
 * @author 肖嘉威
 * @date 2026/12/9 22:52
 */
class GameLayoutLocator(
    private val data: GameLayoutData,
    private val layout: VisualLayoutEnum,
    val viewport: LayoutViewport,
) {
    fun forViewport(layout: VisualLayoutEnum, bounds: PixelRect): GameLayoutLocator =
        data.locator(layout, LayoutViewport(bounds))

    enum class SceneEnum { BOARD, HUB, OPEN_BOX, MATCHING, OVERLAY }
    enum class DeckTrayEnum(val resourceName: String) {
        TOURNAMENT("Tournament"), PRACTICE("AdventurePractice"), FRIENDLY("Friendly")
    }
    enum class FormatPickerEnum(val state: String) {
        STANDARD_CASUAL("2BUTTONS"), STANDARD_WILD("2BUTTONS_WILD"), ALL("3BUTTONS")
    }
    enum class HandPoseEnum {
        DESKTOP, PHONE_COLLAPSED, PHONE_EXPANDED, PHONE_TARGETING, PHONE_TARGETING_LOWERED;

        val reservesHero: Boolean get() = this == PHONE_TARGETING || this == PHONE_TARGETING_LOWERED
    }
    enum class HandSampleEnum { SOURCE, TARGET }
    enum class BoardRowEnum { FRIENDLY, OPPOSING, SECOND_SHOP }
    enum class HeroPowerSlotEnum(val suffix: String) { SINGLE(""), PRIMARY("Alternate"), ADDITIONAL("_Additional") }
    enum class ChoiceModelEnum(val resourceName: String) {
        MINION("Card_Hand_Ally"),
        GOLDEN_MINION("Card_Hand_Ally_Premium"),
        DIAMOND_MINION("Card_Hand_Ally_Diamond"),
        SPELL("Card_Hand_Ability"),
        GOLDEN_SPELL("Card_Hand_Ability_Premium"),
        LOCATION("Card_Hand_Location"),
        GOLDEN_LOCATION("Card_Hand_Location_Premium"),
        WEAPON("Card_Hand_Weapon"),
        GOLDEN_WEAPON("Card_Hand_Weapon_Premium"),
        HERO_CARD("Card_Hand_Hero"),
        GOLDEN_HERO_CARD("Card_Hand_Hero_Premium"),
        HERO_POWER("History_HeroPower"),
        GOLDEN_HERO_POWER("History_HeroPower_Premium"),
        ANOMALY("Card_Hand_BG_Anomaly"),
        TRINKET("Card_Hand_BG_Trinket"),
        HERO("Card_Choice_Hero");

        fun withPremium(premium: Int): ChoiceModelEnum {
            if (premium == 0) return this
            return when (this) {
                MINION -> if (premium == 2) DIAMOND_MINION else GOLDEN_MINION
                SPELL -> GOLDEN_SPELL
                LOCATION -> GOLDEN_LOCATION
                WEAPON -> GOLDEN_WEAPON
                HERO_CARD -> GOLDEN_HERO_CARD
                HERO_POWER -> GOLDEN_HERO_POWER
                else -> this
            }
        }
    }

    enum class BoardModelEnum(val resourceName: String, val shield: String? = null) {
        MINION("Card_Play_Ally"),
        GOLDEN_MINION("Card_Play_Ally_Premium"),
        DIAMOND_MINION("Card_Play_Ally_Diamond"),
        TAUNT("Card_Play_Ally", "GenFX_Taunt_Shield"),
        GOLDEN_TAUNT("Card_Play_Ally_Premium", "GenFX_Taunt_Shield"),
        DIAMOND_TAUNT("Card_Play_Ally_Diamond", "GenFX_Taunt_Shield_Diamond"),
        LOCATION("Card_Play_Location"),
        GOLDEN_LOCATION("Card_Play_Location_Premium"),
        SHOP_SPELL("Card_Play_Bacon_Spell");

        companion object {
            fun minion(premium: Int, taunt: Boolean) = when (premium) {
                2 -> if (taunt) DIAMOND_TAUNT else DIAMOND_MINION
                1, 3 -> if (taunt) GOLDEN_TAUNT else GOLDEN_MINION
                else -> if (taunt) TAUNT else MINION
            }

            fun location(premium: Int) = if (premium == 0) LOCATION else GOLDEN_LOCATION
        }
    }

    data class BoardSlot(val index: Int, val count: Int, val capacity: Int)

    data class BoardCard(
        val model: BoardModelEnum,
        val elite: Boolean = true,
        val signatureId: String? = null,
        val tauntStealth: Boolean = false,
        val targetingEffect: Boolean = false,
        val battlecrySource: Boolean = false,
    )

    enum class CostGemEnum { MANA, COIN, TIER, TIMEWARPED, NONE }

    enum class BannerEnum(val binding: String) {
        TRADEABLE("tradeable"), FORGE("forge"), PREPARE("prepare"), FACTION("faction"), RUNE("rune")
    }

    data class CardDisplay(
        val battlegrounds: Boolean,
        val tier: Boolean,
        val checkSpellTier: Boolean,
        val timewarped: Boolean,
        val discover: Boolean,
        val showCost: Boolean,
        val duos: Boolean,
        val trinketChoice: Boolean,
        val darkGift: Boolean = false,
    )

    data class CardModel(
        val type: ChoiceModelEnum = ChoiceModelEnum.MINION,
        val cardId: String? = null,
        val signature: Boolean = false,
        val elite: Boolean? = null,
        val cost: CostGemEnum = CostGemEnum.MANA,
        val banners: Set<BannerEnum> = emptySet(),
        val multiclass: Boolean = false,
        val quest: Boolean = false,
        val display: CardDisplay? = null,
    )

    data class HandCard(
        val entityId: Int, val model: CardModel = CardModel(), val interactive: Boolean = true,
        val targetingEffect: Boolean = false,
    )
    data class QuestSlot(val description: PixelRect, val progress: PixelRect, val reroll: PixelRect)
    data class QuestJournal(
        val dailyTitle: PixelRect,
        val daily: List<QuestSlot>,
        val weekly: List<QuestSlot>,
        val dismissControl: Located?,
    ) {
        val dismiss: PixelPoint? get() = dismissControl?.clickPoint
    }

    data class Located(
        val anchor: LayoutPixel?,
        val clickPoint: PixelPoint?,
        val hitAreas: List<LayoutPolygon>,
        val outlines: List<LayoutPolygon>,
        val artwork: LayoutPolygon? = null,
        val sampleBand: PixelRect? = null,
        val handSamplingBounds: PixelRect? = null,
        val handVisibility: HandVisibility? = null,
        internal val bandProjection: BandProjection? = null,
        private val hitTest: ((PixelPoint) -> Boolean)? = null,
        private val inputFace: LayoutPolygon? = null,
    ) {
        val sampleBands: List<PixelRect> get() = listOfNotNull(sampleBand)
        val hitBounds: PixelRect? get() = bounds(hitAreas)
        val visibleBounds: PixelRect? get() = if (handVisibility == null) bounds(outlines) else handVisibility.bounds
        val input: ProjectedInput?
            get() = clickPoint?.let {
                val bounds = if (handVisibility == null) hitBounds else handVisibility.bounds
                ProjectedInput(
                    it, bounds, hitAreas, inputFace, handVisibility?.inputBlockers.orEmpty(),
                    hitTest ?: ::containsHit,
                )
            }

        private fun containsHit(point: PixelPoint): Boolean {
            val pixel = LayoutPixel(point.x + 0.5, point.y + 0.5)
            return hitAreas.any { it.contains(pixel) }
        }

        fun adjustmentKey(type: String, state: String): BandAdjustmentKey? =
            sampleBand?.let { bandProjection?.key(type, state, it) }

        fun adjustedBand(adjustment: BandAdjustment?, viewport: PixelRect): PixelRect? {
            val base = sampleBand ?: return null
            if (adjustment == null) return base
            val edited = adjustment.applyTo(base) ?: return null
            if (!viewport.rotatedRect().contains(edited)) return null
            val pixels = edited.roundedPixels()
            if (pixels.width <= 0 || pixels.height <= 0 || !viewport.contains(pixels)) return null
            return pixels.takeIf { bandProjection?.visible(it) != false }
        }

        private fun bounds(areas: List<LayoutPolygon>): PixelRect? {
            if (areas.isEmpty()) return null
            val bounds = areas.map { it.bounds }
            return PixelRect(
                bounds.minOf { it.left },
                bounds.minOf { it.top },
                bounds.maxOf { it.right },
                bounds.maxOf { it.bottom })
        }
    }

    private fun Located.withBand(
        band: PixelRect?, model: String, center: LayoutPixel, exclusions: List<LayoutPolygon>,
        rotation: Double = 0.0, span: ClosedFloatingPointRange<Double>? = null,
    ): Located = if (band == null) this else copy(
        sampleBand = band, bandProjection = BandProjection(model, center, rotation, exclusions, span),
    )

    private val phone = layout == VisualLayoutEnum.PHONE
    private val category = if (phone) "1" else "4"
    private val resources = ConcurrentHashMap<String, Resource>()
    private val aspect = viewport.bounds.width.toDouble() / viewport.bounds.height
    private val board by lazy { resource("BoardStandardGame") }
    private val actors = data.resource("CardActors")
    private val controls = ConcurrentHashMap<ControlProjection, Located>()
    private val hands = mutableMapOf<HandPoseEnum, HandProjection>()
    private val boardRows = ConcurrentHashMap<BoardRowEnum, PixelRect>()
    private val boardCards = mutableMapOf<Pair<BoardRowEnum, Int>, Pair<BoardProjection, Located>>()

    private fun phoneNumber(name: String): Double = data.phoneParameter(name).doubleValue()

    private data class ControlProjection(
        val id: String,
        val scene: SceneEnum,
        val slot: Int?,
        val deckDetails: Boolean,
        val reserveFirstDeckRow: Boolean,
        val node: String?,
        val deckTray: DeckTrayEnum = DeckTrayEnum.TOURNAMENT,
        val heroModel: String? = null,
        val targetingEffect: Boolean = false,
    )

    private data class BoardProjection(
        val count: Int, val card: BoardCard, val capacity: Int, val neighbors: Map<Int, BoardCard>,
    )

    private class HandProjection(
        val cards: List<HandCard>, val locations: Map<Int, Located>, val bodies: List<Collider>,
        val heroOccluders: (Boolean) -> List<LayoutPolygon>,
        sampleBands: (HandSampleEnum) -> Map<Int, Located>,
    ) {
        val sources by lazy { sampleBands(HandSampleEnum.SOURCE) }
        val targets by lazy { sampleBands(HandSampleEnum.TARGET) }
    }

    fun control(
        id: String,
        scene: SceneEnum,
        gameModeSlot: Int? = null,
        deckDetails: Boolean = false,
        reserveFirstDeckRow: Boolean = false,
    ): Located? = projectedControl(ControlProjection(id, scene, gameModeSlot, deckDetails, reserveFirstDeckRow, null))

    fun deckTrayControl(id: String, tray: DeckTrayEnum, deckDetails: Boolean = false): Located? =
        projectedControl(ControlProjection(id, SceneEnum.OPEN_BOX, null, deckDetails, false, null, tray))

    fun formatButton(id: String, picker: FormatPickerEnum): Located? {
        if (binding(id)?.path("resource")?.asText() != "FormatTypePickerPopup") return null
        val control = ControlProjection(
            id, SceneEnum.OPEN_BOX, null, deckDetails = false, reserveFirstDeckRow = false, node = picker.state,
        )
        return projectedControl(control)
    }

    fun controlVisualBounds(id: String, node: String? = null): PixelRect? {
        val scene = controlScene(id) ?: return null
        val located = projectedControl(ControlProjection(id, scene, null, false, false, node)) ?: return null
        return located.visibleBounds ?: located.hitBounds
    }

    /**
     * 整页标记按场景相机和所属挂点换算，控件内的选区以可见轮廓为基准。
     */
    fun templateCoordinates(anchor: String, node: String?): CoordinateTransform? {
        val scene: SceneEnum
        val mount = when (anchor) {
            "TheBox" -> {
                scene = when (node) {
                    "CameraClosedWithDrawer" -> SceneEnum.HUB
                    "CameraOpened" -> SceneEnum.OPEN_BOX
                    else -> return null
                }
                resource(anchor)?.nodes?.firstOrNull()?.pose?.transform()
            }

            "DeckPickerTray" -> {
                scene = SceneEnum.OPEN_BOX
                val tray = resource(if (phone) "DeckPickerTray_phone" else anchor) ?: return null
                val page = DeckTrayEnum.entries.firstOrNull { it.resourceName == node } ?: return null
                deckTrayPose(tray, page)?.transform()
            }

            "BoardStandardGame" -> {
                scene = SceneEnum.BOARD
                val board = board ?: return null
                val bone = board.boundNode(node ?: return null) ?: return null
                val pose = if (phone && (node == "ManaTrayShownBone" || node == "ManaTrayHiddenBone"))
                    bone.phonePose() ?: return null else bone.pose
                board.transform(bone, replacement = pose)
            }

            "SPJWidget", "LuckyDrawWidget" -> {
                scene = SceneEnum.OVERLAY
                val widget = resource(anchor) ?: return null
                val panel = if (node == null) widget.nodes.first() else widget.boundNode(node) ?: return null
                val mount = overlayCenter(camera(scene) ?: return null) ?: return null
                mount * widget.transform(panel)
            }

            "OverlayUI" -> {
                if (node != "heightCanvas") return null
                val camera = camera(SceneEnum.OVERLAY) ?: return null
                return camera.imagePlane(overlayCenter(camera) ?: return null)
            }

            else -> return controlVisualBounds(anchor, node)?.takeIf { it.width > 0 && it.height > 0 }
                ?.let(CoordinateTransform::content)
        } ?: return null
        return camera(scene)?.imagePlane(mount)
    }

    private fun projectedControl(key: ControlProjection): Located? =
        controls[key] ?: locateControl(key)?.let { controls.putIfAbsent(key, it) ?: it }

    private fun locateControl(key: ControlProjection, occluders: List<LayoutPolygon> = emptyList()): Located? {
        val (id, scene, gameModeSlot, deckDetails, reserveFirstDeckRow, visualNode, deckTray) = key
        val binding = binding(id) ?: return null
        val name = binding.path("resource").takeIf(JsonNode::isTextual)?.asText() ?: return null
        if (scene != controlScene(id)) return null
        val sceneCamera = when (name) {
            "SeasonEnd", "RewardBoxes" -> overlayCamera("PerspectiveUI")
            else -> camera(scene)
        } ?: return null
        val owner = resource(name) ?: return null
        if (name == "QuestLog") {
            if (visualNode != null) return null
            return questControl(binding, eventActive = false)
        }
        val slot =
            if (binding.has("gameModeButtonSlot")) gameModeSlot ?: binding["gameModeButtonSlot"].intValue() else null
        val index = if (slot != null) owner.binding("Zone_Friendly_GameModeButton$slot")
        else binding.get("node")?.intValue()
        val model = (key.heroModel ?: binding.get("model")?.asText())?.let { resource(it) ?: return null }
        if (binding.has("deckPage")) {
            if (visualNode != null) return null
            return deck(sceneCamera, owner, model ?: return null, binding, reserveFirstDeckRow, deckTray)
        }
        val node = index?.let { owner.nodes.getOrNull(it) } ?: return null
        if (binding.path("deckAction").asBoolean()) {
            if (visualNode != null) return null
            return deckDrop(26)
        }
        if (name == "BaseUI") return overlayMenu(sceneCamera, owner, node, visualNode)
        if (name == "FormatTypePickerPopup") {
            if (visualNode == null) return null
            val wrapper = owner.boundNode("wrapper") ?: return null
            val wrapperPosition = wrapper.parameters.readVector(visualNode) ?: return null
            val buttonPosition = node.parameters.readVector(visualNode) ?: return null
            val transform = owner.transform(
                node, replacement = node.pose.copy(position = buttonPosition),
                replacementNode = wrapper to wrapper.pose.copy(position = wrapperPosition),
            )
            return locate(sceneCamera, transform.position, node.colliders.map { Collider(transform, it) }, emptyList())
        }
        if (name == "RewardBoxes") {
            if (visualNode != null) return null
            val candidates = (1..rewardsPerPage).map { rewardConfirmation(sceneCamera, owner, node, it) ?: return null }
            return candidates.takeIf { it.isNotEmpty() }?.let {
                Located(null, null, it.flatMap(Located::hitAreas), emptyList())
            }
        }
        if (name in setOf(
                "ReconnectHelper_Dialog", "SeasonEnd", "CardListPopup", "MessageModal", "QuestNotificationPopup",
                "SPJWidget", "LuckyDrawWidget", "RewardTrack_ForgotRewardsPopup",
            )
        ) return overlayDialog(sceneCamera, owner, node, visualNode)
        if (name == "AlertPopup") {
            // 文本排版会在显示时移动按钮。预制体这里只提供模板选区的坐标参照。
            return overlayDialog(sceneCamera, owner, node, visualNode)?.copy(clickPoint = null)
        }
        if (name == "ButtonListMenuDef") return concedeButton(sceneCamera, owner, node, visualNode)
        if (name == "EmoteHandler") {
            if (visualNode != null) return null
            return emoteControl(sceneCamera, owner, node)
        }
        if (name == "RewindTimelineUI") return timelineControl(sceneCamera, owner, node, visualNode)
        if (name == "StarshipHUD") {
            if (visualNode != null) return null
            return starshipControl(sceneCamera, owner, node, binding.path("button").asText())
        }
        if (binding.path("detailDismiss").asBoolean()) {
            if (visualNode != null && visualNode != "detailFrame") return null
            val tray = if (binding.path("practice").asBoolean()) DeckTrayEnum.PRACTICE else deckTray
            return deckDetailDismiss(sceneCamera, owner, node, tray)
        }
        val replacementPose = when {
            scene == SceneEnum.HUB -> hubDrawerPose(owner)
            name == "GameModeDisplay" -> poseAt(owner, "tray", "trayShown") ?: return null
            else -> null
        }
        val mount = when {
            name.startsWith("DeckPickerTray") -> deckTrayPose(owner, deckTray) ?: return null
            name.startsWith("MatchingPopup3D") -> matchingPose(owner) ?: return null
            name.startsWith("BaconLobby") -> owner.nodes.first().pose.copy(position = LayoutVector.ZERO)
            else -> null
        }
        val sceneMount = if (name.startsWith("BaconLobby")) baconLobbyMount(name) ?: return null else null
        val local = owner.transform(node, mount, replacementNode = replacementPose)
        var transform = sceneMount?.times(local) ?: local
        if (deckDetails) {
            val offset = node.parameters.readVector("m_playButtonOffset")
            if (offset != null) transform = transform.copy(position = transform.position + offset)
        }
        val modelPose = model?.nodes?.firstOrNull()?.pose?.let {
            if (binding.path("copyAnchorScale").asBoolean()) LayoutPose.IDENTITY
            else it.copy(position = LayoutVector.ZERO)
        }
        val modelNode = binding.get("modelNode")?.intValue()?.let { model?.nodes?.getOrNull(it) ?: return null }
        val visible = model ?: owner
        if (visualNode != null) {
            val index = visible.binding(visualNode) ?: return null
            val bounds = visible.meshPolygons(
                sceneCamera, modelPose ?: mount, if (model != null) transform else sceneMount, index,
            )
            return bounds.takeIf { it.isNotEmpty() }?.let { Located(null, null, emptyList(), it) }
        }
        if (model?.binding("highlight") != null && modelPose != null && modelNode == null) {
            return locateActor(
                sceneCamera, model, modelPose.targeting(key.targetingEffect), transform, occluders,
                rival = key.id == "match.rival_hero", raised = key.targetingEffect,
                friendlyPower = key.id == "match.friendly_hero_power",
            )
        }
        val pieces = if (model == null) owner.colliders(mount, node.index, replacementPose).let { colliders ->
            if (sceneMount == null) colliders else colliders.map { it.mounted(sceneMount) }
        }
        else model.colliders(modelPose, modelNode?.index).map { it.mounted(transform) }
        val outlines = visible.meshPolygons(
            sceneCamera, if (model != null) modelPose else mount,
            if (model != null) transform else sceneMount,
            if (model == null) node.index else modelNode?.index,
        )
        val position = if (model != null && modelNode != null) {
            transform.point(model.transform(modelNode, modelPose).position)
        } else transform.position
        val face = if (modelPose != null && modelNode == null) {
            model.meshPolygon(sceneCamera, "face", modelPose, transform)
        } else null
        return locate(sceneCamera, position, pieces, outlines, inputFace = face)
    }

    fun hero(
        friendly: Boolean, cardId: String, premium: Int, battlegroundsOverride: Boolean,
        targetingEffect: Boolean = false, handPose: HandPoseEnum? = null, cards: List<HandCard> = emptyList(),
    ): Located? {
        val id = if (friendly) "match.friendly_hero" else "match.rival_hero"
        val type = actors?.path("heroTypes")?.get(cardId)?.intValue()
        val name = when {
            battlegroundsOverride || type == 3 -> "Card_Play_Bacon_Hero"
            type == 4 -> "Card_Play_Guide"
            premium == 2 -> "Card_Play_Hero_Diamond"
            premium == 3 -> signature(cardId, "play")
            else -> null
        }
        val key = ControlProjection(
            id, SceneEnum.BOARD, null, deckDetails = false, reserveFirstDeckRow = false, node = null,
            heroModel = name, targetingEffect = targetingEffect,
        )
        if (!friendly || handPose?.reservesHero != true) return projectedControl(key)
        val hand = handProjection(cards, handPose) ?: return null
        val hero = locateControl(key, hand.heroOccluders(targetingEffect)) ?: return null
        return handHero(hand, hero)
    }

    fun heroPower(friendly: Boolean, slot: HeroPowerSlotEnum, golden: Boolean): Located? {
        val board = board ?: return null
        val side = if (friendly) "Friendly" else "Opposing"
        val zone = board.boundNode("Zone_${side}_HeroPower${slot.suffix}") ?: return null
        val model = resource(if (golden) "Card_Play_HeroPower_Premium" else "Card_Play_HeroPower") ?: return null
        return locateActor(
            camera(SceneEnum.BOARD) ?: return null, model, LayoutPose.IDENTITY, board.transform(zone),
            friendlyPower = friendly,
        )
    }

    private fun locateActor(
        camera: LayoutProjection, model: Resource, pose: LayoutPose, mount: LayoutTransform,
        occluders: List<LayoutPolygon> = emptyList(), rival: Boolean = false, raised: Boolean = false,
        friendlyPower: Boolean = false,
    ): Located {
        val pieces = model.colliders(pose).map { it.mounted(mount) }
        val face = model.meshPolygon(camera, "face", pose, mount)
        val artwork = if (model.binding("artwork") != null) model.meshPolygon(camera, "artwork", pose, mount) else face
        val position = mount.point(pose.position)
        val located = locate(camera, position, pieces, listOfNotNull(face), artwork, inputFace = face)
        val center = camera.pointUnclipped(position) ?: return located
        val segments = model.highlight(camera, pose, mount)
        val excluded = model.decorations(camera, pose, mount) + occluders
        val band = when (model.resourceName) {
            "Card_Play_HeroPower", "Card_Play_HeroPower_Premium" -> face?.let {
                heroPowerBand(it, segments, center, friendlyPower)
            }
            "Card_Play_GameModeButton", "Card_Play_GameModeButton_DarkGift" -> {
                val sides = edgeBands(segments, center, emptyList()) { true }
                tavernButtonBand(sides, center, face?.takeIf { model.resourceName == "Card_Play_GameModeButton_DarkGift" })
            }
            else -> {
                // 头像左上肩避开攻击、生命、护甲和右侧手牌。
                val shoulder = ((face?.bounds?.left ?: center.x.toInt()) + center.x) / 2
                fun edge(parts: List<List<LayoutPixel>>): PixelRect? {
                    val bands = edgeBands(parts, center, excluded, BandClipEnum.FULL_WIDTH) { true }
                        .filter { it.width >= it.height }
                    return bands.filter { it.midpoint().x <= center.x && it.midpoint().y < center.y }
                        .minByOrNull { abs(it.midpoint().x - shoulder) }
                        ?: bands.maxByOrNull { it.width * it.height }
                }
                // 英雄抬起后肩部可能越过屏幕上沿，仅在整幅不可见时重新裁切亮带内半幅。
                edge(segments) ?: edge(model.highlight(camera, pose, mount, innerHalf = true))
            }
        }
        val shape = buildString {
            append(model.resourceName)
            if (rival) append("/RIVAL")
            if (raised) append("/RAISED")
        }
        return located.withBand(band, shape, center, excluded)
    }
    private fun tavernButtonBand(
        edges: List<PixelRect>, center: LayoutPixel, medallion: LayoutPolygon?,
    ): PixelRect? {
        val sides = edges.filter { it.enclosingPixels().let { bounds -> bounds.height > bounds.width } }
        fun longest(right: Boolean) = sides.filter { (it.midpoint().x > center.x) == right }
            .maxByOrNull { maxOf(it.width, it.height) }
        val right = longest(true)
        val left = longest(false)
        val thickness = listOfNotNull(right, left).maxOfOrNull { minOf(it.width, it.height) } ?: return null

        // 普通按钮取亮带内沿，向两侧覆盖渐变区。圆章的静态亮带被本体覆盖，沿模型边缘取色。
        fun stripe(edge: PixelRect, rightSide: Boolean): PixelRect? {
            val x = when {
                medallion != null -> if (rightSide) medallion.bounds.right.toDouble() else medallion.bounds.left.toDouble()
                else -> edge.left + edge.width / 2.0 + (if (rightSide) -thickness else thickness) / 2.0
            }
            val width = if (medallion != null) minOf(edge.width, edge.height)
            else thickness + 2 * maxOf(thickness, 2)
            val length = maxOf(edge.width, edge.height)
            return RotatedRect(x, edge.top + edge.height / 2.0, width.toDouble(), length.toDouble(), 0.0)
                .roundedPixels().takeIf(viewport.bounds::contains)
        }
        return right?.let { stripe(it, true) } ?: left?.let { stripe(it, false) }
    }

    private fun heroPowerBand(
        face: LayoutPolygon, segments: List<List<LayoutPixel>>, center: LayoutPixel, friendly: Boolean,
    ): PixelRect? {
        val (a, b, side) = segments.filter { (a, b) -> abs(b.y - a.y) > abs(b.x - a.x) }
            .maxByOrNull { (a, b) -> a.x + b.x } ?: return null
        val width = (2 * abs(a.turn(b, side)) / hypot(b.x - a.x, b.y - a.y)).roundToInt().coerceAtLeast(1)
        if (friendly) {
            // 沿十点半方向的切线采样，避开顶部费用和右侧手牌。
            val radius = face.bounds.width / 2.0
            val offset = (radius + width / 2.0) / sqrt(2.0)
            // 两端各留一个像素，避免取整后越过十点和十一点边界。
            val length = (2 * radius * tan(Math.toRadians(15.0)) - 2).coerceAtLeast(1.0)
            return RotatedRect(
                center.x - offset, center.y - offset,
                length, maxOf(1.0, width / 2.0), -45.0,
            ).roundedPixels().takeIf { viewport.bounds.contains(it.enclosingPixels()) }
        }
        val left = face.bounds.right
        return PixelRect(left, minOf(a.y, b.y).roundToInt(), left + width, maxOf(a.y, b.y).roundToInt())
            .takeIf(viewport.bounds::contains)
    }

    private fun overlayMenu(camera: LayoutProjection, ui: Resource, menu: Node, visualNode: String?): Located? {
        val bar = ui.boundNode("bnetBar") ?: return null
        val face = ui.boundNode("menuFace") ?: return null
        if (visualNode != null && visualNode != "menuFace" && visualNode != "offlineSection") return null
        val barTransform = ui.transform(bar)
        val barMesh = bar.vertices.map(barTransform::point)
        val initialWidth = barMesh.maxOf { it.x } - barMesh.minOf { it.x }
        if (initialWidth <= 0) return null
        val margin = if (phone) {
            val names = listOf("Min", "Wide", "ExtraWide")
            val values = names.map { bar.parameters.number("HorizontalMargin${it}AspectRatio") ?: return null }
            interpolate(
                LayoutVector(values[0], 0.0, 0.0), LayoutVector(values[1], 0.0, 0.0),
                LayoutVector(values[2], 0.0, 0.0),
            ).x / phoneNumber("menuMarginDivisor")
        } else 0.0
        val view = camera.horizontalBounds()
        val stretch = (view.endInclusive - view.start - 2 * margin + 0.5) / initialWidth
        if (stretch <= 0) return null
        val barPose = bar.pose.copy(scale = bar.pose.scale.copy(x = stretch))
        val resizedBar = ui.transform(bar, replacement = barPose)
        val barRight = rightAnchor(bar.vertices.map(resizedBar::point)).copy(x = view.endInclusive - margin)
        val modelScale = menu.pose.scale * if (phone) phoneNumber("menuScale") else 1.0
        val menuPose = menu.pose.copy(scale = modelScale.copy(x = modelScale.x / stretch))
        val body = menu.colliders.filterIsInstance<LayoutBox>().firstOrNull() ?: return null
        val menuRight = rightAnchor(body.corners(resizedBar * menuPose.transform()))
        val offsetFactor = if (phone) phoneNumber("menuOffsetFactor") else 0.25
        val offset = LayoutVector(-0.03 * stretch * offsetFactor, barPose.scale.y, 0.0)
        val localOffset = resizedBar.inverse()?.direction(barRight + offset - menuRight) ?: return null
        val aligned = menuPose.position + localOffset
        val finalPose = menuPose.copy(
            position = if (phone) aligned.copy(x = aligned.x + phoneNumber("menuOffsetX"), y = phoneNumber("menuY"))
            else aligned
        )
        val menuTransform = resizedBar * finalPose.transform()
        if (visualNode == "offlineSection") {
            val section = ui.boundNode(visualNode) ?: return null
            val local = (ui.transform(menu).inverse() ?: return null) * ui.transform(section)
            val transform = menuTransform * local
            val areas = section.colliders.mapNotNull { it.project(transform, camera) }
            return Located(null, null, areas, emptyList())
        }
        val faceTransform = menuTransform * face.pose.transform()
        val outline = camera.project(face.vertices.map(faceTransform::point))
        if (visualNode != null) return outline?.let { Located(null, null, emptyList(), listOf(it)) }
        return locate(camera, menuTransform.position, listOf(Collider(menuTransform, body)), listOfNotNull(outline))
    }

    private fun rightAnchor(points: List<LayoutVector>) = LayoutVector(
        points.maxOf { it.x },
        (points.minOf { it.y } + points.maxOf { it.y }) / 2,
        points.minOf { it.z },
    )
    fun controlScene(id: String): SceneEnum? = when (binding(id)?.path("resource")?.asText()) {
        "BoardStandardGame", "RewindTimelineUI", "StarshipHUD", "EmoteHandler",
        "VictoryTwoScoop", "BaconTwoScoop" -> SceneEnum.BOARD
        "TheBox" -> SceneEnum.HUB
        "BaseUI", "ReconnectHelper_Dialog", "AlertPopup", "ButtonListMenuDef", "QuestLog",
        "SeasonEnd", "CardListPopup", "MessageModal", "SPJWidget", "LuckyDrawWidget",
        "QuestNotificationPopup", "RewardBoxes", "RewardTrack_ForgotRewardsPopup" -> SceneEnum.OVERLAY
        "MatchingPopup3D", "MatchingPopup3D_phone" -> SceneEnum.MATCHING
        "BaconLobby_PC", "BaconLobby_Phone", "DeckPickerTray", "DeckPickerTray_phone",
        "FormatTypePickerPopup", "AdventureChooser", "AdventureChooser_Phone", "AdventurePractice",
        "PackOpening", "PackOpening_phone", "CollectionManager", "CollectionManager_Phone",
        "BaconCollectionManager", "BaconCollectionManager_Phone", "GameModeDisplay",
        "ArenaLandingPage_ControllerWidget", "ArenaLandingPage_ControllerWidget_phone",
        "LettuceMapDisplay", "TavernBrawl_NoDeck", "TavernBrawl_phone" -> SceneEnum.OPEN_BOX

        else -> null
    }

    private fun binding(id: String): JsonNode? =
        data.control(id)?.let { it.get(if (phone) "phone" else "desktop") ?: it }

    private fun overlayDialog(
        camera: LayoutProjection, dialog: Resource, button: Node, visualNode: String?,
    ): Located? {
        val mount = overlayCenter(camera) ?: return null
        if (visualNode != null) {
            val node = dialog.binding(visualNode) ?: return null
            val outlines = dialog.meshPolygons(camera, mount = mount, within = node)
            val areas = dialog.colliders(within = node).mapNotNull { it.shape.project(mount * it.transform, camera) }
            return Located(null, null, areas, outlines)
        }
        val anchor = mount.point(dialog.transform(button).position)
        return locate(camera, anchor, dialog.colliders(within = button.index).map { it.mounted(mount) }, emptyList())
    }

    val rewardsPerPage: Int
        get() = resource("RewardBoxes")?.nodes?.firstOrNull()?.parameters?.number("m_MaxPackagesPerPage")?.toInt() ?: 0

    fun rewardConfirmation(count: Int): Located? {
        if (count !in 1..rewardsPerPage) return null
        val rewards = resource("RewardBoxes") ?: return null
        val button = rewards.boundNode("done") ?: return null
        val camera = overlayCamera("PerspectiveUI") ?: return null
        return rewardConfirmation(camera, rewards, button, count)
    }

    private fun rewardConfirmation(camera: LayoutProjection, rewards: Resource, button: Node, count: Int): Located? {
        val original = rewards.transform(button).position
        // RewardBoxesDisplay.AllDone 保留单件按钮的姿态，多件时移到本页目标骨骼的平均位置。
        val center = if (count == 1) original else (0 until count).fold(LayoutVector.ZERO) { sum, index ->
            val target = rewards.boundNode("target${count}_$index") ?: return null
            sum + rewards.transform(target).position
        } * (1.0 / count)
        val colliders = rewards.colliders(within = button.index).map { body ->
            body.copy(transform = body.transform.copy(position = body.transform.position + (center - original)))
        }
        return locate(camera, center, colliders, emptyList())
    }

    private fun overlayCenter(camera: LayoutProjection): LayoutTransform? {
        val overlay = resource("OverlayUI") ?: return null
        val center = overlay.boundNode("center") ?: return null
        val canvas = overlay.boundNode("heightCanvas") ?: return null
        val distance = canvas.parameters.number("planeDistance") ?: return null
        val height = canvas.parameters.number("referenceHeight")?.takeIf { it > 0 } ?: return null
        return camera.screenCanvas(distance, height) * center.pose.transform()
    }

    private fun concedeButton(
        camera: LayoutProjection,
        definition: Resource,
        button: Node,
        visualNode: String?
    ): Located? {
        if (visualNode != null) return null
        val canvas = overlayCenter(camera) ?: return null
        val menu = resource("GameMenu") ?: return null
        val bone = menu.boundNode("menuBone") ?: return null
        val definitionPose = definition.nodes.first().pose.copy(scale = LayoutVector.ONE)
        val emptyPosition = button.pose.copy(position = LayoutVector.ZERO)
        val reference = button to emptyPosition
        val vertices = definition.nodes.filter { it.vertices.isNotEmpty() }.flatMap { child ->
            val transform = definition.transform(child, definitionPose, replacementNode = reference)
            child.vertices.map(transform::point)
        }
        if (vertices.isEmpty()) return null
        val container = definition.boundNode("buttonContainer") ?: return null
        val anchor = definition.transform(container, definitionPose).position
        val maxZ = vertices.maxOf { it.z }
        val referenceX = (vertices.minOf { it.x } + vertices.maxOf { it.x }) / 2
        val offset = LayoutVector(anchor.x - referenceX, 0.0, anchor.z - maxZ)
        val mount = canvas * menu.transform(bone)
        val hitAreas = definition.colliders(definitionPose, button.index, reference).map { collider ->
            collider.copy(transform = collider.transform.copy(position = collider.transform.position + offset))
                .mounted(mount)
        }
        val visible = camera.project(vertices.map { mount.point(it + offset) })
        return locate(camera, mount.point(anchor + offset), hitAreas, listOfNotNull(visible))
    }

    fun journalQuestTab(): Located? {
        val camera = camera(SceneEnum.OVERLAY) ?: return null
        val mount = overlayCenter(camera) ?: return null
        val widget = resource("SPJWidget") ?: return null
        val tab = widget.boundNode("questTab") ?: return null
        val bodies = widget.colliders(within = tab.index).map { it.mounted(mount) }
        return locate(camera, mount.point(widget.transform(tab).position), bodies, emptyList())
    }

    private fun journalPopupScale(): String {
        // ScreenResizeDetector 按目标比例下方 0.005 的容差切换档位。
        fun narrowerThan(target: Float) = aspect.toFloat() < target - 0.005f
        return when {
            narrowerThan(5f / 4) -> "SetUp_1x1"
            narrowerThan(4f / 3) -> "SetUp_5x4"
            narrowerThan(3f / 2) -> "SetUp_4x3"
            narrowerThan(16f / 10) -> "SetUp_3x2"
            narrowerThan(64f / 27) -> "SetUp_Wide"
            else -> "SetUp_ExtraWide"
        }
    }

    fun questJournal(eventActive: Boolean = false, popup: Boolean = false): QuestJournal? {
        val camera = camera(SceneEnum.OVERLAY) ?: return null
        val mount = overlayCenter(camera) ?: return null
        val journal = resource(if (popup) "JournalPopup" else "SPJWidget") ?: return null
        val tray = resource("JournalInnerTrayManager") ?: return null
        val log = resource("QuestLog") ?: return null
        val list = resource("QuestList") ?: return null
        val tile = resource("QuestTile") ?: return null
        val journalTray = journal.boundNode("tray") ?: return null
        val trayLog = tray.boundNode("questLog") ?: return null
        val root = journal.nodes.first()
        val pose = if (popup && !phone) {
            root.pose.copy(scale = root.parameters.readVector(journalPopupScale()) ?: return null)
        } else root.pose
        val logMount = mount * journal.transform(journalTray, pose) * tray.transform(trayLog)
        fun questPose(node: Node): LayoutPose? = if (eventActive) {
            node.parameters.readVector("EVENT_ACTIVE")?.let { node.pose.copy(position = it) }
        } else node.pose
        val titlePose = questPose(log.boundNode("dailyTitle") ?: return null) ?: return null
        val title = log.widgetArea(camera, "dailyTitle", logMount, titlePose) ?: return null
        val row = list.boundNode("row") ?: return null
        val tileBounds = tile.boundNode("tile")?.widgetRect ?: return null
        val limit = if (eventActive) "m_maxQuestsPerRowDuringEvent" else "m_maxQuestsPerRow"
        val rowLength = log.nodes.first().parameters.number(limit)?.toInt() ?: return null
        val spacing = row.parameters.number("m_spacing") ?: return null
        fun slots(name: String): List<QuestSlot>? {
            val rowNode = log.boundNode(name) ?: return null
            val rowPose = questPose(rowNode) ?: return null
            val rowMount = logMount * log.transform(rowNode, replacement = rowPose) * list.transform(row)
            val visible = mutableListOf<QuestSlot>()
            for (index in 0 until rowLength) {
                val x = index * (tileBounds.right - tileBounds.left + spacing) - tileBounds.left
                val position = LayoutVector(x, 0.0, 0.0)
                val tileMount = rowMount.copy(position = rowMount.point(position))
                val description = tile.widgetArea(camera, "description", tileMount) ?: break
                val progress = tile.widgetArea(camera, "progress", tileMount) ?: break
                val reroll = tile.widgetArea(camera, "reroll", tileMount) ?: break
                visible += QuestSlot(description, progress, reroll)
            }
            return visible.takeIf { it.isNotEmpty() }
        }

        val daily = slots("dailyList") ?: return null
        val weekly = slots("weeklyList") ?: return null
        if (!popup) {
            val back = control("journal.back", SceneEnum.OVERLAY)
            return QuestJournal(title, daily, weekly, back)
        }
        if (phone) {
            val button = journal.boundNode("back") ?: return null
            val back = overlayDialog(camera, journal, button, null)
            return QuestJournal(title, daily, weekly, back)
        }
        val panel = journal.widgetArea(camera, "panel", mount, root = pose) ?: return null
        val dismiss = journal.widgetArea(camera, "dismiss", mount, root = pose) ?: return null
        val outside = listOf(
            PixelRect(dismiss.left, dismiss.top, dismiss.right, panel.top),
            PixelRect(dismiss.left, panel.bottom, dismiss.right, dismiss.bottom),
            PixelRect(dismiss.left, panel.top, panel.left, panel.bottom),
            PixelRect(panel.right, panel.top, dismiss.right, panel.bottom),
        ).filter { it.width > 0 && it.height > 0 }.maxByOrNull { it.width.toLong() * it.height }
        return QuestJournal(title, daily, weekly, outside?.let { rectangularArea(it, clickable = true) })
    }

    fun questControl(id: String, eventActive: Boolean): Located? {
        val control = binding(id)?.takeIf { it.has("quest") } ?: return null
        return questControl(control, eventActive)
    }

    private fun questControl(control: JsonNode, eventActive: Boolean): Located? {
        val field = control.path("quest").asText()
        val index = control.path("slot").asInt()
        val journal = questJournal(eventActive, popup = field == "dismiss") ?: return null
        val area = when (field) {
            "title" -> journal.dailyTitle
            "dailyDescription" -> journal.daily.getOrNull(index)?.description
            "weeklyDescription" -> journal.weekly.getOrNull(index)?.description
            "dailyProgress" -> journal.daily.getOrNull(index)?.progress
            "weeklyProgress" -> journal.weekly.getOrNull(index)?.progress
            "dailyReroll" -> journal.daily.getOrNull(index)?.reroll
            "weeklyReroll" -> journal.weekly.getOrNull(index)?.reroll
            "dismiss" -> return journal.dismissControl
            else -> null
        } ?: return null
        return rectangularArea(area, clickable = field.endsWith("Reroll"))
    }

    private fun rectangularArea(area: PixelRect, clickable: Boolean): Located {
        val outline = LayoutPolygon(
            listOf(
                LayoutPixel(area.left.toDouble(), area.top.toDouble()),
                LayoutPixel(area.right.toDouble(), area.top.toDouble()),
                LayoutPixel(area.right.toDouble(), area.bottom.toDouble()),
                LayoutPixel(area.left.toDouble(), area.bottom.toDouble()),
            )
        )
        return if (clickable) Located(null, area.midpoint(), listOf(outline), emptyList())
        else Located(null, null, emptyList(), listOf(outline))
    }

    private fun hubDrawerPose(box: Resource): Pair<Node, LayoutPose>? =
        poseAt(box, "drawer", if (phone) "drawerPhone" else "drawerDesktop")

    private fun poseAt(resource: Resource, moving: String, target: String): Pair<Node, LayoutPose>? {
        val node = resource.boundNode(moving) ?: return null
        val destination = resource.boundNode(target) ?: return null
        val parent = resource.nodes[node.parent ?: return null]
        val reference = resource.transform(parent).inverse() ?: return null
        return node to node.pose.copy(position = reference.point(resource.transform(destination).position))
    }

    fun emote(id: String, battlegrounds: Boolean): Located? {
        if (!battlegrounds || id == "match.friendly_hero") return control(id, SceneEnum.BOARD)
        val index = binding(id)?.get("tavernNode")?.intValue() ?: return null
        val handler = resource("BattlegroundsEmoteHandler") ?: return null
        val node = handler.nodes.getOrNull(index) ?: return null
        return emoteControl(camera(SceneEnum.BOARD) ?: return null, handler, node)
    }

    private fun emoteControl(camera: LayoutProjection, handler: Resource, option: Node): Located? {
        val board = board ?: return null
        val hero = board.boundNode("Zone_Friendly_Hero") ?: return null
        val pose = handler.nodes.first().pose.copy(position = board.transform(hero).position)
        val transform = handler.transform(option, pose)
        return locate(camera, transform.position, handler.colliders(pose, option.index), emptyList())
    }

    private fun timelineControl(
        camera: LayoutProjection,
        timeline: Resource,
        node: Node,
        visualNode: String?
    ): Located? {
        if (visualNode != null) return null
        val target = timeline.boundNode("transformTarget") ?: return null
        val parameters = timeline.nodes.first().parameters
        val device = if (phone) "Mobile" else "PC"
        val position = parameters.readVector("m_position$device") ?: return null
        val angles = parameters.readVector("m_rotation$device") ?: return null
        val scale = parameters.readVector("m_scale$device") ?: return null
        val replacement = target to LayoutPose(position, LayoutRotation.eulerDegrees(angles), scale)
        val transform = timeline.transform(node, replacementNode = replacement)
        return locate(
            camera, transform.position, timeline.colliders(within = node.index, replacementNode = replacement),
            emptyList(),
        )
    }

    private fun starshipControl(camera: LayoutProjection, hud: Resource, node: Node, button: String): Located? {
        val root = hud.nodes.first()
        val parameters = root.parameters.path("m_StarshipUIData")
        val device = if (phone) "Mobile" else "PC"
        val position = parameters.readVector("m_Position$device") ?: return null
        val angles = parameters.readVector("m_Rotation$device") ?: return null
        val scale = parameters.readVector("m_Scale$device") ?: return null
        val pose = LayoutPose(position, LayoutRotation.eulerDegrees(angles), scale)
        val replacement = if (phone) {
            val offset = root.parameters.readVector("${button}PositionOffsetMobile") ?: return null
            val initialParent = hud.transform(hud.nodes[node.parent ?: return null])
            val delta = initialParent.inverse()?.direction(offset) ?: return null
            val buttonScale = root.parameters.readVector("${button}ScaleMobile") ?: return null
            node to node.pose.copy(position = node.pose.position + delta, scale = buttonScale)
        } else null
        val transform = hud.transform(node, pose, replacementNode = replacement)
        return locate(
            camera, transform.position, hud.colliders(pose, node.index, replacement), emptyList(),
        )
    }

    private fun signature(cardId: String?, zone: String): String? {
        val frame = cardId?.let { actors?.path("signatureFrames")?.get(it) } ?: return null
        return actors?.path("signatures")?.path(frame.asText())?.get(zone)?.asText()
    }

    fun hasSignature(cardId: String, inPlay: Boolean): Boolean =
        signature(cardId, if (inPlay) "play" else "hand") != null

    private fun boardActor(card: BoardCard): Resource? =
        resource(signature(card.signatureId, "play") ?: card.model.resourceName)

    private fun BoardCard.shieldName(): String? {
        val shield = model.shield ?: return null
        return signature(signatureId, if (tauntStealth) "tauntStealth" else "taunt") ?: shield
    }

    fun boardCard(row: BoardRowEnum, index: Int, count: Int, shape: BoardModelEnum): Located? =
        boardCard(row, index, count, BoardCard(shape))

    @Synchronized
    fun boardCard(
        row: BoardRowEnum,
        index: Int,
        count: Int,
        card: BoardCard,
        capacity: Int = 7,
        neighbors: Map<Int, BoardCard> = emptyMap(),
    ): Located? {
        val slot = row to index
        val request = BoardProjection(count, card, capacity, neighbors)
        boardCards[slot]?.takeIf { it.first == request }?.let { return it.second }
        val result = projectBoardCard(row, index, request) ?: return null
        boardCards[slot] = request.copy(neighbors = neighbors.toMap()) to result
        return result
    }

    private fun projectBoardCard(row: BoardRowEnum, index: Int, request: BoardProjection): Located? {
        val (count, actor, capacity, neighbors) = request
        val projection = camera(SceneEnum.BOARD) ?: return null
        val pose = boardPose(row, index, count, capacity)?.targeting(actor.targetingEffect) ?: return null
        val model = boardActor(actor) ?: return null
        val face = model.meshPolygon(projection, "face", pose)
        val artwork = if (model.binding("artwork") != null) model.meshPolygon(projection, "artwork", pose) else face
        val shield = actor.shieldName()?.let { resource(it) ?: return null }
        val outlines = listOfNotNull(face) + shield?.meshPolygons(projection, null, pose.transform()).orEmpty()
        val excluded = model.decorations(projection, pose, elite = actor.elite).toMutableList()
        val occluders = mutableListOf<Collider>()
        for ((slot, adjacent) in neighbors) {
            if (abs(slot - index) != 1) continue
            // 战吼来源和合法目标同在效果层，来源保留原位。普通层邻牌不遮挡这一层。
            if (actor.targetingEffect && !adjacent.targetingEffect && !adjacent.battlecrySource) continue
            val other = boardPose(row, slot, count, capacity)?.targeting(adjacent.targetingEffect) ?: continue
            val neighbor = boardActor(adjacent) ?: continue
            occluders += neighbor.colliders(other)
            neighbor.meshPolygon(projection, "face", other)?.let { excluded += it }
            excluded += neighbor.decorations(projection, other, elite = adjacent.elite)
            adjacent.shieldName()?.let {
                excluded += resource(it)?.meshPolygons(projection, null, other.transform()).orEmpty()
            }
        }
        val card = locate(projection, pose.position, model.colliders(pose), outlines, artwork, occluders, face)
        val center = projection.pointUnclipped(pose.position) ?: return card
        val span = BoardSlots.ownershipSpan(
            index, count, viewport.bounds.left.toDouble(), viewport.bounds.right.toDouble(),
        ) { slot ->
            if (slot == index) center.x else boardPose(row, slot, count, capacity)
                ?.targeting(neighbors[slot]?.targetingEffect == true)?.let { projection.pointUnclipped(it.position)?.x }
                ?: Double.NaN
        }
        val segments = model.highlight(projection, pose, shield = shield)
        val minion = when (actor.model) {
            BoardModelEnum.LOCATION, BoardModelEnum.GOLDEN_LOCATION, BoardModelEnum.SHOP_SPELL -> false
            else -> true
        }
        val stationary = minion && !actor.targetingEffect
        fun clearance(band: PixelRect): Double {
            val angle = Math.toRadians(band.angleDegrees)
            val radius = (abs(cos(angle)) * band.width + abs(sin(angle)) * band.height) / 2
            val x = (band.left + band.right) / 2.0
            return minOf(x - span.start, span.endInclusive - x) - radius
        }
        fun owned(band: PixelRect) = if (stationary) clearance(band) >= 0 else band.midpoint().x.toDouble() in span

        val shoulder = if (minion && face != null) {
            minionBand(segments, face.bounds, shield != null, actor.targetingEffect, excluded)?.takeIf(::owned)
        } else null

        // 相邻牌的光晕会越过槽位中线，优先取能再留出一条亮带宽度的完整直边。
        var shortEdge: PixelRect? = null
        fun edge(parts: List<List<LayoutPixel>>): PixelRect? {
            val bands = edgeBands(parts, center, excluded, BandClipEnum.FULL_WIDTH) { true }.filter(::owned)
            if (!stationary) return bands.maxByOrNull { it.width * it.height }
            val straight = bands.filter { it.width >= 2 * it.height }
            if (straight.isEmpty()) {
                shortEdge = (bands + listOfNotNull(shortEdge)).maxByOrNull { it.width * it.height }
                return null
            }
            return straight.maxWithOrNull(compareBy<PixelRect> { clearance(it) >= it.height }.thenBy { it.width * it.height })
        }
        // 先避开龙饰，牌框被相邻盾牌遮住时才沿龙饰的发光轮廓取色。
        val band = shoulder ?: edge(segments) ?: if (actor.elite && model.binding("elite") != null) {
            edge(model.highlight(projection, pose, shield = shield, elite = true))
        } else null
        val shape = buildString {
            append(model.resourceName)
            if (shield != null) append('/').append(shield.resourceName)
            if (actor.elite && model.binding("elite") != null) append("/ELITE")
            if (actor.targetingEffect) append("/RAISED")
        }
        return card.withBand(band ?: shortEdge, shape, center, excluded, span = span)
    }

    private fun minionBand(
        segments: List<List<LayoutPixel>>, face: PixelRect, taunt: Boolean, raised: Boolean, excluded: List<LayoutPolygon>,
    ): PixelRect? {
        // 盾牌取上沿，静止随从取右上角平分线对应的弧段，抬升后取左上肩避开指向箭头。
        val angle = when {
            taunt -> 0.0
            raised -> -Math.toDegrees(atan2(face.height.toDouble(), face.width.toDouble()))
            else -> 45.0
        }
        val axes = RotatedRect(0.0, 0.0, 0.0, 0.0, angle)
        fun x(p: LayoutPixel) = axes.localX(p.x, p.y)
        fun y(p: LayoutPixel) = axes.localY(p.x, p.y)
        val (a, b, side) = segments.minByOrNull { minOf(y(it[0]), y(it[1])) } ?: return null
        val length = hypot(b.x - a.x, b.y - a.y)
        if (length <= 0) return null
        val thickness = (2 * abs(a.turn(b, side)) / length).coerceAtLeast(1.0)
        val top = minOf(y(a), y(b))
        val limit = top + thickness
        var left = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var upper = Double.POSITIVE_INFINITY
        var lower = Double.NEGATIVE_INFINITY

        // 将距切线一条亮带厚度内的弧段合并，按每段实际投影的内外边界求包围框。
        for ((start, end, inner) in segments) {
            if (minOf(y(start), y(end)) > limit) continue
            val dx = if (raised) 0.0 else abs(x(inner) - x(start))
            val dy = if (raised) thickness / 2 else abs(y(inner) - y(start))
            fun include(p: LayoutPixel, q: LayoutPixel) {
                if (y(p) > limit) return
                val t = if (y(q) <= limit) 1.0 else (limit - y(p)) / (y(q) - y(p))
                val edge = x(p) + (x(q) - x(p)) * t
                left = minOf(left, minOf(x(p), edge) - dx)
                right = maxOf(right, maxOf(x(p), edge) + dx)
                upper = minOf(upper, y(p) - dy)
                lower = maxOf(lower, minOf(y(q), limit) + dy)
            }
            include(start, end)
            include(end, start)
        }
        if (left >= right || upper >= lower) return null
        val (cx, cy) = axes.point((left + right) / 2, (upper + lower) / 2)
        val band = RotatedRect(cx, cy, right - left, lower - upper, angle).roundedPixels()
        return buildList {
            addVisiblePixels(band, excluded, BandClipEnum.FULL_WIDTH)
        }.filter { it.width >= 2 * it.height }.maxByOrNull { it.width }
    }

    fun boardPosition(row: BoardRowEnum, index: Int, count: Int, capacity: Int = 7): LayoutPixel? =
        boardPose(row, index, count, capacity)?.let { camera(SceneEnum.BOARD)?.point(it.position) }

    fun boardRowBounds(row: BoardRowEnum): PixelRect? {
        boardRows[row]?.let { return it }
        val bounds = listOf(0, 6).flatMap { index ->
            BoardModelEnum.entries.map { shape ->
                projectBoardCard(row, index, BoardProjection(7, BoardCard(shape), 7, emptyMap()))?.visibleBounds ?: return null
            }
        }
        return PixelRect(
            bounds.minOf { it.left }, bounds.minOf { it.top },
            bounds.maxOf { it.right }, bounds.maxOf { it.bottom },
        ).also { boardRows[row] = it }
    }

    val detectionAreas: List<PixelRect> by lazy { projectDetectionAreas() }
    val blankInput: ProjectedInput? by lazy {
        detectionAreas.firstOrNull()?.let { ProjectedInput(it.midpoint(), it) }
    }

    private fun projectDetectionAreas(): List<PixelRect> {
        val board = board ?: return emptyList()
        val camera = camera(SceneEnum.BOARD) ?: return emptyList()
        fun zone(name: String) = board.worldBounds(name)?.project(LayoutPose.IDENTITY.transform(), camera)?.bounds
        fun button(id: String) = control(id, SceneEnum.BOARD)?.hitBounds

        val row = zone("Zone_Opposing_Play") ?: return emptyList()
        val rowTop = BoardModelEnum.entries.minOf { shape ->
            val card = projectBoardCard(BoardRowEnum.OPPOSING, 0, BoardProjection(1, BoardCard(shape), 7, emptyMap()))
                ?: return emptyList()
            minOf(row.top, card.visibleBounds?.top ?: row.top, card.hitBounds?.top ?: row.top)
        }
        val hand = zone("Zone_Opposing_Hand") ?: return emptyList()
        val power = button("match.rival_hero_power") ?: return emptyList()
        val hero = button("match.rival_hero") ?: return emptyList()
        val freeze = button("battlegrounds.freeze") ?: return emptyList()
        val upgrade = button("battlegrounds.upgrade") ?: return emptyList()
        val deck = zone("deckActionArea") ?: return emptyList()
        val pass = zone("PassActionArea") ?: return emptyList()
        return listOf(
            PixelRect(
                maxOf(power.right, freeze.right), maxOf(power.top, freeze.top),
                minOf(row.right, deck.left), minOf(rowTop, power.bottom),
            ),
            PixelRect(
                maxOf(row.left, pass.right), maxOf(hand.bottom, upgrade.bottom),
                minOf(hero.left, upgrade.left), rowTop,
            ),
        ).filter(viewport.bounds::contains)
    }

    fun battlefieldDrop(): PixelPoint? = battlefieldInput()?.point

    fun battlefieldInput(): ProjectedInput? = battlefieldInput(untargetedSpell = false)

    fun untargetedSpellInput(): ProjectedInput? = battlefieldInput(untargetedSpell = true)

    private fun battlefieldInput(untargetedSpell: Boolean): ProjectedInput? {
        val camera = camera(SceneEnum.BOARD) ?: return null
        val friendly = boardPose(BoardRowEnum.FRIENDLY, 0, 1, 7) ?: return null
        val opposing = boardPose(BoardRowEnum.OPPOSING, 0, 1, 7) ?: return null
        val center = camera.point((friendly.position + opposing.position) * 0.5) ?: return null
        val point = PixelPoint(center.x.roundToInt(), center.y.roundToInt())
        val board = board ?: return null
        val field = board.binding("BattlefieldHitbox") ?: return null
        val bodies = board.colliders(within = field)
        val deck = board.worldBounds("deckActionArea") ?: return null
        val pass = board.worldBounds("PassActionArea") ?: return null
        fun accepts(p: PixelPoint): Boolean {
            val ray = camera.ray(p)
            return bodies.any { it.hit(ray) != null } && deck.intersect(ray) == null && pass.intersect(ray) == null
        }
        if (!accepts(point)) return null
        if (untargetedSpell) {
            val body = bodies.singleOrNull() ?: return null
            val area = body.shape.project(body.transform, camera) ?: return null
            val blockers = listOf(deck, pass).mapNotNull { it.project(LayoutPose.IDENTITY.transform(), camera) }
            return ProjectedInput(point, area.bounds, listOf(area), null, blockers, ::accepts)
        }
        val rowGap = abs((camera.point(friendly.position) ?: return null).y - center.y)
        val dx = (rowGap * 0.45).toInt()
        val dy = (rowGap * 0.12).toInt()
        val area = PixelRect(point.x - dx, point.y - dy, point.x + dx + 1, point.y + dy + 1)
        return ProjectedInput(point, area, emptyList(), null, emptyList(), ::accepts)
    }

    /**
     * 随从落位按棋盘槽距选取，磁力合体保留决定左右站位的横坐标。
     */
    fun boardDrop(point: PixelPoint, spacing: Double, magnetic: Boolean): ProjectedInput {
        val dx = if (magnetic) 0 else (spacing * 0.15).toInt()
        val dy = (spacing * 0.10).toInt()
        val area = PixelRect(
            maxOf(point.x - dx, viewport.bounds.left), maxOf(point.y - dy, viewport.bounds.top),
            minOf(point.x + dx + 1, viewport.bounds.right), minOf(point.y + dy + 1, viewport.bounds.bottom),
        )
        return ProjectedInput(point, area)
    }

    fun deckDrop(cardCount: Int): Located? {
        require(cardCount >= 0)
        val board = board ?: return null
        val bounds = board.worldBounds("deckActionArea") ?: return null
        val thickness = when {
            cardCount > 19 -> "Full"
            cardCount > 13 -> "75"
            cardCount > 6 -> "50"
            cardCount > 1 -> "25"
            else -> "1"
        }
        val top = board.boundNode("deckTop$thickness") ?: return null
        val camera = camera(SceneEnum.BOARD) ?: return null
        val position = board.transform(top).position
        val outline = if (cardCount == 0) null
        else board.meshPolygon(camera, "deckFace$thickness", board.nodes.first().pose)
        val anchor = camera.point(position)
        val click = anchor?.let { PixelPoint(it.x.roundToInt(), it.y.roundToInt()) }
            ?.takeIf { bounds.intersect(camera.ray(it)) != null }
        val projected = bounds.project(LayoutPose.IDENTITY.transform(), camera)
        return Located(
            anchor, click, listOfNotNull(projected), listOfNotNull(outline),
            hitTest = { bounds.intersect(camera.ray(it)) != null })
    }

    private fun cardTags(cardId: String?): Set<Int>? =
        cardId?.let { actors?.path("cardTags")?.get(it) }?.mapTo(mutableSetOf(), JsonNode::intValue)

    fun isElite(cardId: String): Boolean? = cardTags(cardId)?.contains(114)

    private fun appearance(card: CardModel): CardModel {
        val tags = cardTags(card.cardId)
        val banners = if (tags == null) card.banners else buildSet {
            // Actor 对牌库动作及符文先读取 EntityDef，阵营还会检查实体。
            if (1720 in tags) add(BannerEnum.TRADEABLE)
            if (2785 in tags) add(BannerEnum.FORGE)
            if (4354 in tags) add(BannerEnum.PREPARE)
            if (2196 in tags || 2197 in tags || 2198 in tags) add(BannerEnum.RUNE)
            if (482 in tags || 483 in tags || 484 in tags || 3457 in tags || 3458 in tags || 3469 in tags ||
                BannerEnum.FACTION in card.banners
            ) add(BannerEnum.FACTION)
        }
        val flags = tags.orEmpty()
        val display = card.display
        val quest = card.quest || 3567 in flags ||
                display?.battlegrounds == true && (462 in flags || 2732 in flags)
        val cost = if (display == null) card.cost else {
            val tier = display.tier || display.checkSpellTier && 1440 in flags
            when {
                tier && !display.showCost ->
                    if (display.timewarped || 4503 in flags) CostGemEnum.TIMEWARPED else CostGemEnum.TIER
                display.discover && quest && !display.showCost && card.cost == CostGemEnum.COIN -> CostGemEnum.NONE
                tier && card.cost == CostGemEnum.MANA -> CostGemEnum.NONE
                else -> card.cost
            }
        }
        return card.copy(
            elite = tags?.contains(114) ?: card.elite, banners = banners,
            multiclass = tags?.contains(476) ?: card.multiclass, quest = quest, cost = cost,
        )
    }

    private fun handActor(card: CardModel): Resource? {
        val name = if (card.signature) signature(card.cardId, "hand") else null
        return resource(name ?: card.type.resourceName)
    }

    private fun Resource.handShape(card: CardModel, raised: Boolean = false) = buildString {
        append(resourceName)
        if (card.elite == true && binding("elite") != null) append("/ELITE")
        if (card.display?.darkGift == true) append("/DARK_GIFT")
        if (raised) append("/RAISED")
    }

    fun choiceCard(
        index: Int,
        count: Int,
        model: CardModel,
        sourceCardId: String?,
    ): Located? {
        if (index !in 0 until count) return null
        val trinket = model.display?.trinketChoice ?: (model.type == ChoiceModelEnum.TRINKET)
        val board = board ?: return null
        val manager = resource("ChoiceCardMgr")?.nodes?.firstOrNull()?.parameters ?: return null
        val common = manager.path("m_CommonData")
        val choice = manager.path("m_ChoiceData")
        val bone = choice.path(if (trinket) "m_BGTrinketFriendlyBoneName" else "m_FriendlyBoneName").asText()
        val anchor = board.boundNode(if (phone) "${bone}_phone" else bone) ?: return null
        val width = common.number(if (trinket) "m_FriendlyCardWidthTrinket" else "m_FriendlyCardWidth") ?: return null
        val adjusted = count > common.path("m_MaxCardsBeforeAdjusting").intValue()
        val duos = model.display?.duos == true
        var scale = if (adjusted) common.choiceScale(count, duos) ?: return null else 1.0
        var gap = if (adjusted) {
            val padding = choice.deviceNumber("m_HorizontalPadding${choiceSize(count)}Cards") ?: return null
            if (duos) maxOf(padding / 2, choice.deviceNumber("m_HorizontalPaddingSixPlusCards") ?: return null)
            else padding
        } else choice.number("m_HorizontalPadding") ?: return null
        if (trinket) {
            gap *= choice.deviceNumber("m_HorizontalPaddingTrinketMultiplier") ?: return null
            if (adjusted) scale *= common.deviceNumber("m_TrinketCardAdditionalScale") ?: return null
        }
        val sourceOffset = if (phone && sourceCardId != null) {
            data.phoneParameter("choiceOffsets").path(sourceCardId).doubleValue()
        } else 0.0
        val x = (index - (count - 1) / 2.0) * (width * scale + gap) + sourceOffset
        val position = board.transform(anchor).position + LayoutVector(x, 0.0, 0.0)
        val pose = LayoutPose(position, board.rotation(anchor), anchor.pose.scale * scale)
        if (model.display?.darkGift == true) {
            val effect = if (model.display.battlegrounds) "BaconFX_DarkGift_Choice_Reveal_Battlegrounds"
            else "EDRFX_DarkGift_Choice_Reveal"
            val params = resource(effect)?.nodes?.firstOrNull()?.parameters ?: return null
            val offset = params.path("x").path(count.toString()).get(index)?.doubleValue() ?: return null
            val device = params.path(if (phone) "phone" else "desktop")
            val move = device.readVector("move") ?: return null
            val size = device.readVector("scale") ?: return null
            val origin = pose.transform().point(LayoutVector(offset, 0.0, 0.0)) + move
            val adjustedScale = LayoutVector(pose.scale.x * size.x, pose.scale.y * size.y, pose.scale.z * size.z)
            return locateChoice(model, pose.copy(position = origin, scale = adjustedScale))
        }
        return locateChoice(model, pose)
    }

    private fun choiceSize(count: Int): String = when (count) {
        4 -> "Four"
        5 -> "Five"
        else -> "SixPlus"
    }

    private fun JsonNode.choiceScale(count: Int, duos: Boolean): Double? {
        val scale = deviceNumber("m_${choiceSize(count)}CardScale") ?: return null
        return if (duos) maxOf(scale * 0.8, deviceNumber("m_SixPlusCardScale") ?: return null) else scale
    }

    fun firstChoice(
        count: Int, model: CardModel, sourceCardId: String?, subOptions: Boolean,
        parentBoardSlot: BoardSlot? = null,
    ): Located? = if (subOptions) subOptionCard(0, count, model, parentBoardSlot)
    else choiceCard(0, count, model, sourceCardId)

    private fun locateChoice(input: CardModel, pose: LayoutPose, subOption: Boolean = false): Located? {
        val type = appearance(input)
        val camera = camera(SceneEnum.BOARD) ?: return null
        val model = handActor(type) ?: return null
        val bodies = model.colliders(pose)
        val outlines = listOfNotNull(model.meshPolygon(camera, "face", pose))
        val card = locate(
            camera, pose.position, bodies, outlines, model.meshPolygon(camera, "artwork", pose),
            inputFace = outlines.firstOrNull(),
        )
        val center = camera.pointUnclipped(pose.position) ?: return card
        val segments = model.highlight(camera, pose, card = type)
        val decorations = model.decorations(camera, pose, card = type)
        fun sampled(band: PixelRect?) = card.withBand(band, model.handShape(type), center, decorations)
        val spell = type.type == ChoiceModelEnum.SPELL || type.type == ChoiceModelEnum.GOLDEN_SPELL
        val darkGiftFace = when (type.type) {
            ChoiceModelEnum.MINION, ChoiceModelEnum.GOLDEN_MINION, ChoiceModelEnum.DIAMOND_MINION ->
                outlines.firstOrNull()?.takeIf { type.display?.darkGift == true }
            else -> null
        }
        if (!subOption && (spell || darkGiftFace != null)) {
            choiceHighlight(segments, center, decorations, darkGiftFace)?.let {
                return sampled(it)
            }
        }
        val bands = edgeBands(segments, center, decorations, BandClipEnum.OUTER_HALF) { true }
        val band = bands.maxWithOrNull(compareBy<PixelRect> {
            val bounds = it.enclosingPixels()
            if (spell && !subOption) bounds.width > bounds.height && it.midpoint().y < center.y
            else bounds.height > bounds.width && it.midpoint().x > center.x
        }.thenBy { maxOf(it.width, it.height) })
        if (spell && subOption && band != null && band.midpoint().x > center.x) {
            // 抉择悬停会使亮带中心泛白，沿模型右缘外移一条完整亮带，避开底部暗角。
            val face = card.visibleBounds ?: return card
            val side = band.enclosingPixels()
            val artwork = card.artwork?.bounds ?: side
            val halfWidth = minOf(band.width, band.height)
            val left = face.right + 2 * halfWidth - halfWidth / 2
            val top = maxOf(artwork.top, side.top)
            val bottom = minOf(artwork.bottom, side.bottom)
            if (top < bottom && left + halfWidth <= viewport.bounds.right) {
                return sampled(PixelRect(left, top, left + halfWidth, bottom))
            }
        }
        return sampled(band)
    }

    private fun choiceHighlight(
        segments: List<List<LayoutPixel>>, center: LayoutPixel, decorations: List<LayoutPolygon>,
        darkGiftFace: LayoutPolygon?,
    ): PixelRect? {
        var best: PixelRect? = null
        var side: PixelRect? = null
        for ((a, b, edge) in segments) {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val length = hypot(dx, dy)
            if (length <= 0.0) continue
            val width = maxOf(1.0, 2 * abs(a.turn(b, edge)) / length)
            if (length <= width) continue
            var x = (a.x + b.x) / 2
            var y = (a.y + b.y) / 2
            val vertical = abs(dy) > abs(dx)
            if (darkGiftFace != null) {
                if (!vertical || x >= center.x) continue
                // 黑暗之赐沿左侧亮带的外法线找到牌面最外缘，从该处向外采一条完整亮带。
                val sign = if (a.turn(b, center) > 0) -1.0 else 1.0
                val nx = -sign * dy / length
                val ny = sign * dx / length
                val offset = darkGiftFace.points.maxOf { (it.x - x) * nx + (it.y - y) * ny } + width / 2
                x += nx * offset
                y += ny * offset
            } else if (!vertical && y >= center.y) continue
            val band = RotatedRect(x, y, length, width, Math.toDegrees(atan2(dy, dx))).roundedPixels()
            val parts = buildList { addVisiblePixels(band, decorations, BandClipEnum.FULL_WIDTH) }
            for (part in parts) {
                if (part.width < part.height) continue
                // 法术优先顶部，龙饰遮住整段时取侧边。
                if (darkGiftFace == null && vertical) {
                    if (part.width > (side?.width ?: 0)) side = part
                } else if (part.width > (best?.width ?: 0)) best = part
            }
        }
        return best ?: side
    }

    fun mulliganCard(index: Int, count: Int, model: CardModel): Located? {
        if (count !in 3..4 || index !in 0 until count) return null
        val pose = startingCardPose(index, count, hero = false) ?: return null
        return locateChoice(model, pose)
    }

    fun mulliganHero(index: Int, count: Int): Located? {
        val pose = heroChoicePose(index, count) ?: return null
        val model = resource("Bacon_Leaderboard_Hero") ?: return null
        val camera = camera(SceneEnum.BOARD) ?: return null
        val face = model.meshPolygon(camera, "face", pose) ?: return null
        val hero = locate(camera, pose.position, model.colliders(pose), listOf(face), inputFace = face)
        val center = camera.pointUnclipped(pose.position) ?: return hero
        val bands = edgeBands(model.highlight(camera, pose, name = "selectionGlow"), center, emptyList()) { true }
        return hero.withBand(bands.maxByOrNull { it.width * it.height }, model.resourceName, center, emptyList())
    }

    fun mulliganHeroReroll(index: Int, count: Int): Located? {
        val pose = heroChoicePose(index, count) ?: return null
        val model = resource("Bacon_Leaderboard_Hero") ?: return null
        val socket = model.boundNode("reroll") ?: return null
        val button = resource("Button_Framed_Bacon_Reroll") ?: return null
        val buttonPose = button.nodes.first().pose.copy(position = LayoutVector.ZERO)
        val mount = model.transform(socket, pose)
        val camera = camera(SceneEnum.BOARD) ?: return null
        val meshes = button.meshPolygons(camera, buttonPose, mount)
        return locate(camera, mount.position, button.colliders(buttonPose).map { it.mounted(mount) }, meshes)
    }

    private fun heroChoicePose(index: Int, count: Int): LayoutPose? {
        if (count !in 2..4 || index !in 0 until count) return null
        // TB_BaconShop 给两名候选在左右补锁定槽，三名候选只在右侧补槽。
        val slot = if (count == 2) index + 1 else index
        return startingCardPose(slot, 4, hero = true)
    }

    private fun startingHandZone(heroLobby: Boolean): Pair<LayoutTransform, LayoutBox>? {
        // Board.FindBone 先查棋盘本身，手机酒馆使用公共布局的起手区域。
        val owner = (if (heroLobby && !phone) resource("BaconBoard") else board) ?: return null
        val area = owner.boundNode("StartingHandZone") ?: return null
        val bounds = area.colliders.filterIsInstance<LayoutBox>().singleOrNull() ?: return null
        return owner.transform(area) to bounds
    }

    private fun startingCardPose(index: Int, count: Int, hero: Boolean): LayoutPose? {
        val board = board ?: return null
        val (transform, zoneBox) = startingHandZone(hero) ?: return null
        val hand = board.boundNode("Zone_Friendly_Hand") ?: return null
        val spacing = zoneBox.wholeWidth(transform) * (if (phone) phoneNumber("mulliganSpacingScale") else 1.0) / count
        val depthOffset = if (hero) {
            if (phone) phoneNumber("mulliganHeroDepth") else 0.2
        } else {
            if (phone) phoneNumber("mulliganCardDepth") else -0.3
        }
        val position = LayoutVector(
            transform.position.x + (index - (count - 1) / 2.0) * spacing,
            board.transform(hand).position.y + if (phone) phoneNumber("mulliganOffsetY") else 0.0,
            transform.position.z + depthOffset,
        )
        val size = when {
            phone -> phoneNumber("mulliganScale")
            hero -> 1.5
            else -> 1.1
        }
        return LayoutPose(position, LayoutRotation.IDENTITY, LayoutVector(size, if (hero) 1.1 else 0.28, size))
    }

    fun mulliganConfirm(heroLobby: Boolean = false): Located? {
        val board = board ?: return null
        val (area) = startingHandZone(heroLobby) ?: return null
        val hand = board.boundNode("Zone_Friendly_Hand") ?: return null
        val hero = board.boundNode("Zone_Friendly_Hero") ?: return null
        val camera = camera(SceneEnum.BOARD) ?: return null
        val position = LayoutVector(
            area.position.x, board.transform(hand).position.y,
            board.transform(hero).position.z - if (phone && heroLobby) phoneNumber("mulliganConfirmOffsetZ") else 0.0
        )
        if (heroLobby) {
            val manager = resource("MulliganManager") ?: return null
            val pose = LayoutPose.IDENTITY.copy(position = position)
            val face = manager.meshPolygon(camera, "confirmFace", pose) ?: return null
            // Clickable 按网格接收输入，取始终可见的按钮面，避开发光和悬停特效。
            return Located(camera.point(position), face.bounds.midpoint(), listOf(face), listOf(face))
        }
        val button = resource("MulliganButton") ?: return null
        val pose = button.nodes.first().pose.copy(
            position = position, rotation = LayoutRotation.eulerDegrees(LayoutVector(90.0, 90.0, 90.0)),
        )
        val face = button.meshPolygon(camera, "face", pose)
        return locate(camera, position, button.colliders(pose), listOfNotNull(face), inputFace = face)
    }

    fun subOptionCard(index: Int, count: Int, model: CardModel, parentBoardSlot: BoardSlot?): Located? {
        if (count < 2 || index !in 0 until count) return null
        val manager = resource("ChoiceCardMgr")?.nodes?.firstOrNull()?.parameters ?: return null
        val options = manager.path("m_SubOptionData")
        val name = options.path("m_BoneName").asText()
        val board = board ?: return null
        val anchor = board.boundNode(if (phone) "${name}_phone" else name) ?: return null
        val center = board.transform(anchor).position
        val common = manager.path("m_CommonData")
        val width = common.number("m_FriendlyCardWidth") ?: return null
        val adjusted = count > common.path("m_MaxCardsBeforeAdjusting").intValue()
        val gap = options.number(if (adjusted) "m_PhoneMaxAdjacentCardXOffset" else "m_AdjacentCardXOffset") ?: return null
        val scale = if (adjusted) common.choiceScale(count, model.display?.duos == true) ?: return null else 1.0
        val x = if (!phone && parentBoardSlot != null && count == 2) {
            val (parentIndex, total, capacity) = parentBoardSlot
            val parent = boardPose(BoardRowEnum.FRIENDLY, parentIndex, total, capacity)?.position?.x ?: return null
            val margin = options.number("m_MinionParentXOffset") ?: return null
            when {
                parentIndex >= 5 -> parent - width * 1.5 - gap - margin + index * (width + gap)
                parentIndex == 0 && total > 6 -> parent + width / 2 + margin + index * (width + gap)
                else -> parent + (index - 0.5) * (width + 2 * margin)
            }
        } else center.x + (index - (count - 1) / 2.0) * (width + gap)
        val pose = LayoutPose(center.copy(x = x), board.rotation(anchor), anchor.pose.scale * scale)
        return locateChoice(model, pose, subOption = true)
    }

    private fun JsonNode.deviceNumber(name: String): Double? =
        path(name).deviceValue(category).takeIf(JsonNode::isNumber)?.doubleValue()

    @Synchronized
    fun hand(cards: List<HandCard>, handPose: HandPoseEnum, sample: HandSampleEnum? = null): Map<Int, Located> {
        val result = handProjection(cards, handPose) ?: return emptyMap()
        return when (sample) {
            HandSampleEnum.SOURCE -> result.sources
            HandSampleEnum.TARGET -> result.targets
            null -> result.locations
        }
    }

    private fun handHero(hand: HandProjection, hero: Located): Located? {
        val zone = board ?: return null
        val camera = camera(SceneEnum.BOARD) ?: return null
        val hitbox = zone.boundNode("handHeroHitbox") ?: return null
        val bodies = zone.colliders(within = hitbox.index)

        // 留位碰撞体只维持指向。点击必须同时命中英雄 Actor，且不能落在手牌 stand-in 上。
        val areas = bodies.mapNotNull { it.shape.project(it.transform, camera) }
        val hitTest = { point: PixelPoint ->
            val pixel = LayoutPixel(point.x + 0.5, point.y + 0.5)
            val ray = camera.ray(point)
            hero.hitAreas.any { it.contains(pixel) } && bodies.any { it.hit(ray) != null } &&
                    hand.bodies.none { it.hit(ray) != null }
        }
        return hero.copy(clickPoint = clickPoint(areas, hitTest), hitTest = hitTest)
    }

    @Synchronized
    private fun handProjection(cards: List<HandCard>, handPose: HandPoseEnum): HandProjection? =
        hands[handPose]?.takeIf { it.cards == cards }
            ?: projectHand(cards.toList(), handPose)?.also { hands[handPose] = it }

    private fun projectHand(cards: List<HandCard>, handPose: HandPoseEnum): HandProjection? {
        if (cards.isEmpty() || cards.map { it.entityId }.toSet().size != cards.size ||
            (handPose == HandPoseEnum.DESKTOP) == phone
        ) return null
        val projection = camera(SceneEnum.BOARD) ?: return null
        val zone = board ?: return null
        val hand = zone.boundNode("Zone_Friendly_Hand") ?: return null
        val collider = hand.colliders.filterIsInstance<LayoutBox>().firstOrNull() ?: return null
        val standIn = resource("Card_Collider_Standin") ?: return null
        val expanded = handPose == HandPoseEnum.PHONE_EXPANDED || handPose.reservesHero
        val handParameters = hand.parameters
        val local = if (expanded) {
            val position = handParameters.readVector("m_enlargedHandPosition") ?: return null
            // ZoneHand.SetFriendlyHeroTargetingMode 只下移进入瞄准时已经展开的手牌。
            val offset = if (handPose == HandPoseEnum.PHONE_TARGETING_LOWERED)
                handParameters.number("m_handHidingDistance") ?: return null else 0.0
            hand.pose.copy(
                position = position.copy(z = position.z - offset),
                scale = handParameters.readVector("m_enlargedHandScale") ?: return null,
            )
        } else hand.pose
        val transform = zone.transform(hand, replacement = local)
        val center = transform.point(collider.center)
        val targetWidth = if (handPose.reservesHero) handParameters.number("m_heroWidthInHand") ?: return null else 0.0
        val availableWidth = collider.wholeWidth(transform) - targetWidth
        if (availableWidth <= 0) return null
        val defaultSpacing =
            if (expanded) handParameters.path("m_enlargedHandDefaultCardSpacing").doubleValue() else 1.270804
        val spacing = minOf(defaultSpacing, availableWidth / cards.size)
        val scale = if (phone) handParameters.readVector("m_enlargedHandCardScale") ?: return null
        else LayoutVector(0.62, 0.125, 0.62)
        val poses = cards.indices.map { i ->
            val distance = i - (cards.size - 1) / 2.0
            val yaw = if (cards.size > 3) distance * (40 + 2 * cards.size) / (cards.size - 1) else 0.0
            val bend = if (cards.size > 3) distance * distance / (6 * cards.size) else 0.0
            val stagger = if (yaw > 0) sin(Math.toRadians(yaw)) * spacing / 2 else 0.0
            val targetOffset = when {
                cards.size % 2 == 0 -> if (i < cards.size / 2) -targetWidth / 2 else targetWidth / 2
                i <= cards.size / 2 -> -targetWidth
                else -> 0.0
            }
            LayoutPose(
                center + LayoutVector(distance * spacing + targetOffset, 0.0, -bend - stagger),
                LayoutRotation.yawAndRoll(yaw, -7.5), scale,
            )
        }
        val bodies = cards.indices.map { i -> if (cards[i].interactive) standIn.colliders(poses[i]) else emptyList() }
        val occluders = cards.indices.map { i -> bodies.filterIndexed { j, _ -> i != j }.flatten() }
        val faces = cards.map { appearance(it.model) }
        val models = faces.map { handActor(it) ?: return null }
        val hitAreas = bodies.map { group -> group.mapNotNull { it.shape.project(it.transform, projection) } }
        val outlines = models.mapIndexed { i, model -> model.meshPolygon(projection, "face", poses[i]) }
        val decorations = models.mapIndexed { i, model -> model.decorations(projection, poses[i], card = faces[i]) }
        // ZoneHand 的负向翻滚使右侧手牌在重叠处更靠近相机。装饰和牌面都能遮住后方卡牌。
        val foreground = cards.indices.map { i ->
            (i + 1 until cards.size).flatMap { j -> listOfNotNull(outlines[j]) + decorations[j] }
        }
        val locations = cards.indices.associate { i ->
            val pose = poses[i]
            val model = models[i]
            val sampling = model.handSamplingBounds(projection, pose)
            val visible = outlines[i]?.let {
                val axes = sampling?.rotatedRect() ?: run {
                    val center = projection.pointUnclipped(pose.position) ?: return null
                    val top = projection.pointUnclipped(pose.position + pose.transform().zAxis) ?: return null
                    val angle = Math.toDegrees(atan2(top.x - center.x, center.y - top.y))
                    RotatedRect(center.x, center.y, 0.0, 0.0, angle)
                }
                HandVisibility(it, axes, foreground[i], hitAreas[i], hitAreas.drop(i + 1).flatten()) { pixel ->
                    firstHit(projection, bodies[i], occluders[i], pixel)
                }
            }
            cards[i].entityId to Located(
                projection.point(pose.position), visible?.clickPoint, hitAreas[i], emptyList(),
                artwork = model.meshPolygon(projection, "artwork", pose),
                handSamplingBounds = sampling,
                handVisibility = visible,
                hitTest = visible?.let { it::accepts },
            )
        }
        // InputManager 只抬起合法目标的 Actor，ZoneHand 的 stand-in 仍按原位处理点击。
        val rendered = poses.mapIndexed { i, pose -> pose.targeting(cards[i].targetingEffect) }
        val targetFaces by lazy {
            cards.indices.map { i ->
                if (!cards[i].targetingEffect) outlines[i] else models[i].meshPolygon(projection, "face", rendered[i])
            }
        }
        val targetDecorations by lazy {
            cards.indices.map { i ->
                if (!cards[i].targetingEffect) decorations[i]
                else models[i].decorations(projection, rendered[i], card = faces[i])
            }
        }

        fun heroOccluders(raised: Boolean) = cards.indices.flatMap { i ->
            if (raised && !cards[i].targetingEffect) emptyList()
            else listOfNotNull(targetFaces[i]) + targetDecorations[i]
        }
        return HandProjection(cards, locations, bodies.flatten(), ::heroOccluders) { sample ->
            val target = sample == HandSampleEnum.TARGET
            fun raised(i: Int) = target && cards[i].targetingEffect
            val artwork = cards.indices.map { i ->
                if (!raised(i)) locations.getValue(cards[i].entityId).artwork
                else models[i].meshPolygon(projection, "artwork", rendered[i])
            }
            val surfaces = if (target) targetFaces else outlines
            val ornaments = (if (target) targetDecorations else decorations).flatten()
            cards.indices.associate { i ->
                val id = cards[i].entityId
                val card = locations.getValue(id)
                val raised = raised(i)
                val pose = if (raised) rendered[i] else poses[i]
                val center = projection.pointUnclipped(pose.position) ?: return@associate id to card
                val bounds = card.visibleBounds ?: return@associate id to card
                val sampling = if (raised) models[i].handSamplingBounds(projection, pose) else card.handSamplingBounds
                val axes = (sampling ?: bounds).rotatedRect()
                val segments = models[i].highlight(projection, pose, card = faces[i])
                val exclusions = ornaments + surfaces.drop(i + 1).filterNotNull()
                val band = handBand(sample, axes, segments, center, exclusions, artwork.take(i).filterNotNull(), raised) {
                    if (raised) card.clickPoint != null else firstHit(projection, bodies[i], occluders[i], it)
                }
                id to card.withBand(band, models[i].handShape(faces[i], raised), center, exclusions, axes.angleDegrees)
            }
        }
    }

    private fun LayoutPose.targeting(raised: Boolean) = if (!raised) this else copy(
        position = transform().point(LayoutVector(0.0, 0.8, 0.0)),
        scale = scale.copy(x = scale.x * 1.08, z = scale.z * 1.08),
    )
    private fun handBand(
        sample: HandSampleEnum, axes: RotatedRect, segments: List<List<LayoutPixel>>, center: LayoutPixel,
        exclusions: List<LayoutPolygon>, behind: List<LayoutPolygon>, raised: Boolean, visible: (PixelPoint) -> Boolean,
    ): PixelRect? {
        // 右牌压住前一张的右边。升起后还要按牌面局部对角线区分左侧与顶角。
        fun left(rect: PixelRect): Boolean {
            val angle = Math.toRadians(rect.angleDegrees - axes.angleDegrees)
            val vertical = (abs(sin(angle)) > abs(cos(angle))) == (rect.width >= rect.height)
            if (!vertical) return false
            val x = rect.left + rect.width / 2.0
            val y = rect.top + rect.height / 2.0
            val dx = axes.localX(x, y)
            return dx < 0 && (!raised || -dx * axes.height >= abs(axes.localY(x, y)) * axes.width)
        }
        val order = compareBy<PixelRect> { left(it) }.thenBy { it.width * it.height }
        fun bands(clip: BandClipEnum, blocked: List<LayoutPolygon>) =
            edgeBands(segments, center, blocked, clip, visible)

        fun outer() = bands(BandClipEnum.OUTER_HALF, exclusions).maxWithOrNull(order)
        // 后方原画会混色，但不遮挡亮带。来源保留完整的左侧段，另一条干净直边更大时才换边。
        val clear = if (behind.isEmpty()) exclusions else exclusions + behind
        val full = bands(BandClipEnum.FULL_WIDTH, clear)
        fun straightEdge() = full.filter { it.width >= 2 * it.height }.maxWithOrNull(order)
        if (!raised) {
            val source = sample == HandSampleEnum.SOURCE
            val all = if (behind.isNotEmpty() && (source || full.isEmpty())) {
                bands(BandClipEnum.FULL_WIDTH, exclusions)
            } else full
            val band = all.maxWithOrNull(order) ?: return outer()
            if (!source || behind.isEmpty()) return band
            return straightEdge()?.takeIf { it.width * it.height > band.width * band.height } ?: band
        }
        val edge = straightEdge()
        if (edge != null && !left(edge)) return edge
        val half = bands(BandClipEnum.OUTER_HALF, clear)
        if (edge == null) return half.maxWithOrNull(order) ?: full.maxWithOrNull(order) ?: outer()
        // 左侧靠近牌面的一半受牌面遮挡，只取与同一段相交的外半幅。
        val frame = edge.rotatedRect()
        return half.filter {
            val x = it.left + it.width / 2.0
            val y = it.top + it.height / 2.0
            it.angleDegrees == edge.angleDegrees &&
                    2 * abs(frame.localX(x, y)) < it.width + frame.width &&
                    2 * abs(frame.localY(x, y)) < it.height + frame.height
        }.maxByOrNull { it.width * it.height } ?: edge
    }

    private fun boardPose(row: BoardRowEnum, index: Int, count: Int, capacity: Int): LayoutPose? {
        if (index !in 0 until count || capacity < 7 || row == BoardRowEnum.FRIENDLY && count > capacity) return null
        val board = board ?: return null
        val area = board.boundNode(
            when (row) {
                BoardRowEnum.FRIENDLY -> "Zone_Friendly_Play"
                BoardRowEnum.OPPOSING -> "Zone_Opposing_Play"
                BoardRowEnum.SECOND_SHOP -> "Zone_Second_Shop_Play"
            }
        ) ?: return null
        val bounds = area.colliders.filterIsInstance<LayoutBox>().firstOrNull() ?: return null
        val scaled = area.pose.copy(scale = area.pose.scale * (7.0 / capacity))
        val transform = board.transform(area, replacement = scaled)
        val widthScale = if (phone) data.phoneParameter("boardWidths").required(count.coerceAtMost(7)).doubleValue() else 1.0
        val width = bounds.wholeWidth(transform) / 7 * widthScale
        val position = transform.point(bounds.center) + LayoutVector((index - (count - 1) / 2.0) * width, 0.0, 0.0)
        return LayoutPose(position, board.rotation(area), scaled.scale * (if (phone) phoneNumber("boardScale") else 1.0))
    }

    private fun camera(scene: SceneEnum): LayoutProjection? {
        return when (scene) {
            SceneEnum.BOARD -> {
                val boardCameras = resource(if (phone) "BoardCameras_phone" else "BoardCameras") ?: return null
                val node = boardCameras.boundNode("Main Camera") ?: return null
                val pose = if (phone) node.phonePose() ?: return null else node.pose
                val location = boardCameras.transform(node, replacement = pose).position
                node.camera?.let {
                    LayoutProjection(
                        LayoutPose(location, boardCameras.rotation(node), LayoutVector.ONE),
                        it,
                        viewport
                    )
                }
            }

            SceneEnum.HUB, SceneEnum.OPEN_BOX, SceneEnum.MATCHING -> {
                val box = resource("TheBox") ?: return null
                val camera = box.boundNode("TheBoxCamera")?.camera ?: return null
                val name = if (scene == SceneEnum.HUB) "CameraClosedWithDrawer" else "CameraOpened"
                val anchor = box.boundNode(name) ?: return null
                val position = box.transform(anchor).position
                val adjusted = if (phone) interpolate(
                    box.transform(box.boundNode("${name}_MinAspectRatio") ?: return null).position,
                    position,
                    box.transform(box.boundNode("${name}_ExtraWideAspectRatio") ?: return null).position,
                ) else position
                LayoutProjection(LayoutPose(adjusted, box.rotation(anchor), LayoutVector.ONE), camera, viewport)
            }

            SceneEnum.OVERLAY -> overlayCamera("BnetCamera")
        }
    }

    private fun overlayCamera(name: String): LayoutProjection? {
        val overlay = resource("OverlayCameras") ?: return null
        val node = overlay.boundNode(name) ?: return null
        val pose = LayoutPose(overlay.transform(node).position, overlay.rotation(node), LayoutVector.ONE)
        return LayoutProjection(pose, node.camera ?: return null, viewport)
    }

    private fun Node.phonePose(): LayoutPose? {
        val position = interpolate(
            parameters.readVector("m_minLocalPosition") ?: return null,
            parameters.readVector("m_wideLocalPosition") ?: return null,
            parameters.readVector("m_extraWideLocalPosition") ?: return null,
        )
        return pose.copy(position = position)
    }

    private fun interpolate(small: LayoutVector, wide: LayoutVector, extraWide: LayoutVector): LayoutVector {
        val wideAspect = phoneNumber("wideAspect")
        return if (aspect <= wideAspect) {
            val minAspect = phoneNumber("minAspect")
            small + (wide - small) * ((aspect - minAspect) / (wideAspect - minAspect)).coerceIn(0.0, 1.0)
        } else {
            val extraWideAspect = phoneNumber("extraWideAspect")
            wide + (extraWide - wide) * ((aspect - wideAspect) / (extraWideAspect - wideAspect)).coerceIn(0.0, 1.0)
        }
    }

    private fun baconLobbyMount(name: String): LayoutTransform? {
        val bacon = resource("Bacon") ?: return null
        val displayAnchor = bacon.boundNode("display") ?: return null
        val display = resource("BaconDisplay") ?: return null
        val lobby = display.boundNode(name) ?: return null
        val tray = display.boundNode("Root") ?: return null
        val shown = display.boundNode(if (phone) "trayPhone" else "trayDesktop") ?: return null
        val shownPose = tray.pose.copy(position = shown.pose.position)
        return bacon.transform(displayAnchor) * display.transform(lobby, replacementNode = tray to shownPose)
    }

    private fun deckTrayPose(tray: Resource, scene: DeckTrayEnum): LayoutPose? {
        val display = resource(scene.resourceName) ?: return null
        val pose = tray.nodes.first().pose
        if (scene == DeckTrayEnum.TOURNAMENT) {
            val root = display.nodes.first()
            val position = root.parameters.path("m_deckPickerPosition").deviceValue(category).vectorOrNull() ?: return null
            return LayoutPose(root.pose.transform().point(position), root.pose.rotation * pose.rotation, pose.scale)
        }
        // GameUtils.SetParent 保留托盘的世界旋转和局部缩放。
        val mount = display.transform(display.boundNode("deckTray") ?: return null)
        return pose.copy(
            position = mount.position,
            scale = LayoutVector(
                sqrt(mount.xAxis.dot(mount.xAxis)) * pose.scale.x,
                sqrt(mount.yAxis.dot(mount.yAxis)) * pose.scale.y,
                sqrt(mount.zAxis.dot(mount.zAxis)) * pose.scale.z,
            ),
        )
    }

    private fun deckDetailDismiss(
        camera: LayoutProjection,
        tray: Resource,
        catcher: Node,
        scene: DeckTrayEnum,
    ): Located? {
        val mount = deckTrayPose(tray, scene) ?: return null
        val shown = poseAt(tray, "details", "detailsShown") ?: return null
        val frame = tray.boundNode("detailFrame") ?: return null
        val frameTransform = tray.transform(frame, mount, replacementNode = shown)
        val outline = camera.project(frame.vertices.map(frameTransform::point))
        val transform = tray.transform(catcher, mount, replacementNode = shown)
        val bodies = tray.colliders(mount, catcher.index, shown)
        val backdrop = bodies.singleOrNull()?.let { it.shape.project(it.transform, camera) }?.bounds ?: return null
        val panels = tray.colliders(mount, frame.index, shown).toMutableList()
        if (scene == DeckTrayEnum.TOURNAMENT) {
            // 排名侧栏独立滑出。收起点须避开普通牌框和使用 DeckDisplayConfig 偏移的牌框。
            val ranked = tray.boundNode("rankedDetails") ?: return null
            val target = tray.boundNode("rankedShown") ?: return null
            val offset = ranked.parameters.readVector("m_rankedTrayShownBoneOffset") ?: return null
            val open = frameTransform * ranked.pose.copy(position = target.pose.position).transform()
            for (shape in ranked.colliders) {
                panels += Collider(open, shape)
                panels += Collider(open.copy(position = open.position + offset), shape)
            }
        }
        val panelLeft = panels.mapNotNull { it.shape.project(it.transform, camera)?.bounds?.left }.minOrNull()
            ?: return null
        val outside = backdrop.copy(right = minOf(panelLeft, backdrop.right))
        if (outside.width <= 0 || !firstHit(camera, bodies, panels, outside.midpoint())) return null
        return rectangularArea(outside, clickable = true).copy(
            anchor = camera.point(transform.position), outlines = listOfNotNull(outline),
            hitTest = { firstHit(camera, bodies, panels, it) },
        )
    }

    private fun deck(
        projection: LayoutProjection,
        tray: Resource,
        model: Resource,
        binding: JsonNode,
        reserveFirstRow: Boolean,
        scene: DeckTrayEnum,
    ): Located? {
        val page = resource(binding.path("deckPage").asText()) ?: return null
        val parameters = page.nodes.first().parameters
        val place = binding.path("slot").asInt(-1) + if (reserveFirstRow) 3 else 0
        if (place !in 0 until parameters.path("m_maxCustomDecksToDisplay").asInt()) return null
        val pageRoot = tray.boundNode("pageRoot") ?: return null
        val upperPage = tray.boundNode("upperPage") ?: return null
        val mount = tray.transform(pageRoot, deckTrayPose(tray, scene) ?: return null)
        val start = parameters.readVector("m_customDeckStart") ?: return null
        val scale = parameters.readVector("m_customDeckScale") ?: return null
        val spacingX = parameters.path("m_customDeckHorizontalSpacing").doubleValue()
        val spacingZ = parameters.path("m_customDeckVerticalSpacing").doubleValue()
        val location =
            upperPage.pose.position + start + LayoutVector(-(place % 3) * spacingX, 0.0, (place / 3) * spacingZ)
        val part = LayoutPose(location, page.nodes.first().pose.rotation, scale).transform()
        val transform = mount * part
        val prefab = model.nodes.first().pose
        val actual = prefab.copy(
            position = transform.position,
            scale = LayoutVector(
                sqrt(transform.xAxis.dot(transform.xAxis)) * prefab.scale.x,
                sqrt(transform.yAxis.dot(transform.yAxis)) * prefab.scale.y,
                sqrt(transform.zAxis.dot(transform.zAxis)) * prefab.scale.z,
            ),
        )
        return locate(projection, transform.position, model.colliders(actual), emptyList())
    }

    private fun matchingPose(popup: Resource): LayoutPose? {
        val root = popup.nodes.first()
        val start = root.parameters.path("m_startPosition").deviceValue(category).vectorOrNull() ?: return null
        val size =
            root.parameters.path("m_scaleAfterPunch").deviceValue(category).takeIf(JsonNode::isNumber)?.doubleValue()
                ?: return null
        return root.pose.copy(position = start + LayoutVector(0.02, 0.02, 0.02), scale = LayoutVector.ONE * size)
    }

    private fun locate(
        projection: LayoutProjection,
        position: LayoutVector,
        bodies: List<Collider>,
        outlines: List<LayoutPolygon>,
        artwork: LayoutPolygon? = null,
        occluders: List<Collider> = emptyList(),
        inputFace: LayoutPolygon? = null,
    ): Located {
        val anchor = projection.point(position)
        val areas = bodies.mapNotNull { it.shape.project(it.transform, projection) }
        val hitTest = { point: PixelPoint -> firstHit(projection, bodies, occluders, point) }
        return Located(
            anchor, clickPoint(areas, hitTest), areas, outlines, artwork, hitTest = hitTest, inputFace = inputFace,
        )
    }

    private fun clickPoint(areas: List<LayoutPolygon>, visible: (PixelPoint) -> Boolean): PixelPoint? =
        areas.firstNotNullOfOrNull { area ->
            val bounds = area.bounds
            if (bounds.width <= 0 || bounds.height <= 0) return@firstNotNullOfOrNull null
            val midpoint = bounds.midpoint()
            if (visible(midpoint)) return@firstNotNullOfOrNull midpoint
            val search = sequence {
                val step = maxOf(1, minOf(bounds.width, bounds.height) / 24)
                for (y in bounds.top until bounds.bottom step step) {
                    for (x in bounds.left until bounds.right step step) yield(PixelPoint(x, y))
                }
            }
            search.filter(visible).minByOrNull {
                val dx = it.x - midpoint.x
                val dy = it.y - midpoint.y
                dx * dx + dy * dy
            }
        }

    private fun firstHit(
        projection: LayoutProjection, bodies: List<Collider>, occluders: List<Collider>, point: PixelPoint,
    ): Boolean {
        val ray = projection.ray(point)
        val own = bodies.mapNotNull { it.hit(ray) }.minOrNull() ?: return false
        return occluders.none { (it.hit(ray) ?: Double.POSITIVE_INFINITY) <= own }
    }

    private enum class BandClipEnum { PIXELS, OUTER_HALF, FULL_WIDTH }

    private fun edgeBands(
        segments: List<List<LayoutPixel>>,
        center: LayoutPixel,
        exclusions: List<LayoutPolygon>,
        clip: BandClipEnum = BandClipEnum.PIXELS,
        visible: (PixelPoint) -> Boolean,
    ): List<PixelRect> = segments.flatMap { (a, b, side) ->
        val dx = b.x - a.x
        val dy = b.y - a.y
        val length = hypot(dx, dy)
        if (length <= 0.0) return@flatMap emptyList()
        val width = (2 * abs(a.turn(b, side)) / length).coerceAtLeast(1.0)
        val subdivisions = (length / width).roundToInt().coerceAtLeast(1)
        val angle = Math.toDegrees(atan2(dy, dx))
        // 静态牌框贴图的内半幅可能被牌面挡住。
        val outerHalf = clip == BandClipEnum.OUTER_HALF
        val thickness = if (outerHalf) maxOf(1.0, width / 2) else width
        val normal = if (a.turn(b, center) > 0) -1.0 else 1.0
        val offset = normal * (width - thickness) / 2
        val startX = a.x - dy * offset / length
        val startY = a.y + dx * offset / length
        // 先按亮带外接框剔除远处的装饰三角形，保留取整时可能接触的边界像素。
        val margin = thickness / 2 + 1
        val left = minOf(startX, startX + dx) - margin
        val right = maxOf(startX, startX + dx) + margin
        val top = minOf(startY, startY + dy) - margin
        val bottom = maxOf(startY, startY + dy) + margin
        val nearby = exclusions.filter { polygon ->
            val bounds = polygon.bounds
            bounds.right >= left && bounds.left <= right && bounds.bottom >= top && bounds.top <= bottom
        }
        buildList {
            fun exposed(j: Int): Boolean {
                val fraction = (j + 0.5) / subdivisions
                val x = a.x + dx * fraction
                val y = a.y + dy * fraction
                if (outerHalf) {
                    val point = LayoutPixel(startX + dx * fraction, startY + dy * fraction)
                    if (!viewport.bounds.containsPoint(PixelPoint(point.x.roundToInt(), point.y.roundToInt())) ||
                        nearby.any { it.contains(point) }
                    ) return false
                }
                val towards = hypot(center.x - x, center.y - y)
                if (towards <= width) return false
                val inset = 1.5 * width / towards
                return visible(PixelPoint(
                    (x + (center.x - x) * inset).roundToInt(),
                    (y + (center.y - y) * inset).roundToInt(),
                ))
            }
            // 逐段判断遮挡，同一直边上相邻的可见段只投影和取整一次。
            var start = 0
            for (j in 0..subdivisions) {
                if (j < subdivisions && exposed(j)) continue
                val first = start
                start = j + 1
                if (first == j) continue
                val fraction = (first + j) / (2.0 * subdivisions)
                val band = RotatedRect(
                    startX + dx * fraction, startY + dy * fraction, length * (j - first) / subdivisions, thickness, angle,
                )
                addVisiblePixels(band.roundedPixels(), nearby, clip)
            }
        }
    }

    private fun MutableList<PixelRect>.addVisiblePixels(
        pixels: PixelRect, exclusions: List<LayoutPolygon>, clip: BandClipEnum,
    ) {
        if (pixels.width < 1 || pixels.height < 1) return
        val band = pixels.rotatedRect()
        val bounds = pixels.enclosingPixels()
        val viewport = viewport.bounds
        val left = maxOf(bounds.left, viewport.left)
        val top = maxOf(bounds.top, viewport.top)
        val right = minOf(bounds.right, viewport.right)
        val bottom = minOf(bounds.bottom, viewport.bottom)
        if (left >= right || top >= bottom) return
        val area = LayoutPolygon(band.corners().map { (x, y) -> LayoutPixel(x, y) })
        val overlapping = exclusions.filter(area::intersects)
        if (overlapping.isEmpty() && viewport.contains(bounds)) {
            add(pixels)
            return
        }
        // 与采色器共用像素中心判定，跨过视口或装饰边界时只保留未遮挡的连续区间。
        if (overlapping.any { shape -> area.points.all(shape::contains) }) return
        if (clip != BandClipEnum.PIXELS) {
            // 在亮带局部坐标内裁掉被遮挡的列，保留沿牌框方向的连续区域。
            var start = 0
            val before = size
            val half = band.width / 2
            for (i in 0..pixels.width) {
                if (i < pixels.width) {
                    val (cx, cy) = band.point(i + 0.5 - half, 0.0)
                    val strip = band.copy(centerX = cx, centerY = cy, width = 1.0)
                    if (viewport.contains(strip.enclosingPixels()) &&
                        overlapping.none(LayoutPolygon(strip.corners().map { (x, y) -> LayoutPixel(x, y) })::intersects)
                    ) continue
                }
                val length = i - start
                if (length > 0) {
                    val (cx, cy) = band.point((start + i) / 2.0 - half, 0.0)
                    for (trim in 0..minOf(length - 1, 2)) {
                        val rect = band.copy(centerX = cx, centerY = cy, width = (length - trim).toDouble()).roundedPixels()
                        if (!viewport.contains(rect)) continue
                        val shape = LayoutPolygon(rect.rotatedRect().corners().map { (x, y) -> LayoutPixel(x, y) })
                        if (overlapping.none(shape::intersects)) {
                            add(rect)
                            break
                        }
                    }
                }
                start = i + 1
            }
            if (size != before || clip == BandClipEnum.FULL_WIDTH) return
        }
        fun addRow(from: Int, to: Int, y: Int) {
            val previous = lastOrNull()
            if (previous != null && previous.angleDegrees == 0.0 &&
                previous.left == from && previous.right == to && previous.bottom == y
            ) this[lastIndex] = previous.copy(bottom = y + 1)
            else add(PixelRect(from, y, to, y + 1))
        }
        for (y in top until bottom) {
            var start = -1
            for (x in left until right) {
                val visible = band.containsPixel(x, y) && overlapping.none { it.contains(LayoutPixel(x + 0.5, y + 0.5)) }
                if (visible && start < 0) start = x
                if (!visible && start >= 0) {
                    addRow(start, x, y)
                    start = -1
                }
            }
            if (start >= 0) addRow(start, right, y)
        }
    }

    private fun resource(name: String): Resource? {
        resources[name]?.let { return it }
        val source = data.resource(name) ?: return null
        return resources.computeIfAbsent(name) { Resource(it, source, category) }
    }

    private data class Collider(val transform: LayoutTransform, val shape: LayoutShape) {
        private val inverse = transform.inverse()

        fun mounted(parent: LayoutTransform) = Collider(parent * transform, shape)

        fun hit(ray: LayoutRay): Double? = inverse?.let {
            shape.intersect(LayoutRay(it.point(ray.origin), it.direction(ray.direction), ray.depth))
        }
    }

    private class Resource(val resourceName: String, source: JsonNode, category: String) {
        private val bindings = source.path("bindings")
        val nodes = source.path("nodes").mapIndexed { index, json ->
            Node(index, json, category, bindings.has("face") && bindings.has("highlight"))
        }

        fun binding(name: String): Int? = bindings.get(name)?.intValue()
        fun boundNode(name: String): Node? = binding(name)?.let(nodes::getOrNull)

        fun worldBounds(name: String): LayoutBox? {
            val area = boundNode(name) ?: return null
            val shape = area.colliders.filterIsInstance<LayoutBox>().singleOrNull() ?: return null
            val corners = shape.corners(transform(area))
            val lower = LayoutVector(corners.minOf { it.x }, corners.minOf { it.y }, corners.minOf { it.z })
            val upper = LayoutVector(corners.maxOf { it.x }, corners.maxOf { it.y }, corners.maxOf { it.z })
            return LayoutBox((lower + upper) * 0.5, upper - lower)
        }

        fun transform(
            node: Node,
            root: LayoutPose? = null,
            replacement: LayoutPose? = null,
            replacementNode: Pair<Node, LayoutPose>? = null,
        ): LayoutTransform {
            val parent = node.parent?.let { transform(nodes[it], root, replacementNode = replacementNode) }
            val pose = replacement ?: replacementNode?.takeIf { it.first == node }?.second
                ?: if (parent == null && root != null) root else node.pose
            return if (parent == null) pose.transform() else parent * pose.transform()
        }

        fun rotation(node: Node): LayoutRotation =
            node.parent?.let { rotation(nodes[it]) * node.pose.rotation } ?: node.pose.rotation

        fun colliders(
            root: LayoutPose? = null, within: Int? = null, replacementNode: Pair<Node, LayoutPose>? = null,
        ): List<Collider> = nodes
            .filter { inside(it, within) }
            .flatMap { node ->
                node.colliders.map {
                    Collider(
                        transform(node, root, replacementNode = replacementNode),
                        it
                    )
                }
            }

        fun meshPolygons(
            camera: LayoutProjection,
            root: LayoutPose? = null,
            mount: LayoutTransform? = null,
            within: Int? = null,
        ): List<LayoutPolygon> = nodes.filter { it.vertices.isNotEmpty() && inside(it, within) }.mapNotNull { node ->
            val local = transform(node, root)
            val world = if (mount == null) local else mount * local
            camera.project(node.vertices.map(world::point))
        }

        fun meshPolygon(
            camera: LayoutProjection, name: String, root: LayoutPose, mount: LayoutTransform? = null,
        ): LayoutPolygon? {
            val node = boundNode(name) ?: return null
            val local = transform(node, root)
            val world = mount?.times(local) ?: local
            return camera.project(node.vertices.map(world::point))
        }

        fun decorations(
            camera: LayoutProjection, root: LayoutPose, mount: LayoutTransform? = null, elite: Boolean = true,
            card: CardModel? = null,
        ): List<LayoutPolygon> = buildList {
            fun exclude(vararg keys: String) {
                for (key in keys) {
                    val index = binding(key) ?: continue
                    val node = nodes[index]
                    val indices = node.triangles
                    if (indices == null) {
                        addAll(meshPolygons(camera, root, mount, index))
                    } else {
                        val local = transform(node, root)
                        val world = mount?.times(local) ?: local
                        addAll(camera.projectTriangles(node.vertices.map(world::point), indices))
                    }
                }
            }
            if (card?.elite ?: elite) exclude("elite")
            exclude("attack", "health", "armor", "nameBanner", "rarityGem")
            when (card?.cost) {
                CostGemEnum.MANA -> exclude("mana", "manaShadow")
                CostGemEnum.COIN -> exclude("coin")
                CostGemEnum.TIER -> exclude("tier", "tierShadow", "tierStars")
                CostGemEnum.TIMEWARPED -> exclude("tierTimewarped", "tierTimewarpedShadow", "tierTimewarpedStars")
                CostGemEnum.NONE -> Unit
                null -> exclude("mana", "manaShadow", "coin")
            }
            if (card != null) {
                if (card.multiclass) exclude("multiclassRibbon", "multiclassShadow")
                for (banner in card.banners) {
                    val key = banner.binding
                    exclude("${key}Banner", "${key}Shadow")
                    if (banner == BannerEnum.FACTION) exclude("factionIcon")
                }
            }
        }

        private val silhouettes = ConcurrentHashMap<Triple<Resource?, Boolean, Boolean>, List<List<LayoutVector>>>()

        // 商店法术的肩部和底座宽于侧框。沿外层倒角取跨过牌面中线的左右两条直边。
        private fun shopSpellSides(vertices: List<LayoutVector>): List<LayoutVector> {
            val ends = ArrayList<LayoutVector>(4)
            for (side in listOf(-1, 1)) {
                val rim = vertices.maxByOrNull { side * it.x } ?: return emptyList()
                val edge = vertices.filter { it.y == rim.y && side * it.x > 0 }
                ends += edge.filter { it.z < 0 }.maxByOrNull { it.z } ?: return emptyList()
                ends += edge.filter { it.z > 0 }.minByOrNull { it.z } ?: return emptyList()
            }
            return ends
        }

        private fun silhouette(
            plane: Node, shield: Resource?, elite: Boolean, innerHalf: Boolean,
        ): List<List<LayoutVector>> {
            val renderSize = plane.parameters.number("m_SilouetteRenderSize") ?: return emptyList()
            val clipSize = plane.parameters.number("m_SilouetteClipSize") ?: return emptyList()
            val face = boundNode("face") ?: return emptyList()
            val shopSpell = resourceName == BoardModelEnum.SHOP_SPELL.resourceName
            val vertices = if (shopSpell) shopSpellSides(face.vertices) else face.vertices
            val points = vertices.map(transform(face, LayoutPose.IDENTITY)::point).toMutableList()
            // HighlightRender 把启用的龙饰与牌面一起渲染。商店法术只使用远离龙饰的两条侧边。
            if (elite && !shopSpell) boundNode("elite")?.let { dragon ->
                points += dragon.vertices.map(transform(dragon, LayoutPose.IDENTITY)::point)
            }
            if (shield != null) {
                val frame = shield.boundNode("face") ?: return emptyList()
                points += frame.vertices.map(shield.transform(frame)::point)
            }
            val bands = LayoutHighlight.bands(
                points, transform(plane, LayoutPose.IDENTITY), plane.highlightPlane, renderSize, clipSize,
                plane.highlightMask, innerHalf,
            )
            if (!shopSpell) return bands
            // 两侧之间的连线不属于牌框。侧边仅取贴近轮廓的内半幅，避开外侧衰减光晕。
            return bands.mapNotNull { (start, end, core) ->
                if (start.x * end.x <= 0) return@mapNotNull null
                val inset = (core - start) * 0.5
                listOf(start + inset, end + inset, core)
            }
        }

        fun highlight(
            camera: LayoutProjection, root: LayoutPose, mount: LayoutTransform? = null, shield: Resource? = null,
            name: String = "highlight", card: CardModel? = null, elite: Boolean = false, innerHalf: Boolean = false,
        ): List<List<LayoutPixel>> {
            val plane = boundNode(name) ?: return emptyList()
            val local = transform(plane, root)
            val world = mount?.times(local) ?: local
            val bands = plane.bands(card) ?: if (name == "highlight") {
                silhouettes.computeIfAbsent(Triple(shield, elite, innerHalf)) {
                    silhouette(plane, shield, elite, innerHalf)
                }
            } else return emptyList()
            return bands.mapNotNull { segment ->
                segment.map { camera.pointUnclipped(world.point(it)) ?: return@mapNotNull null }
            }
        }

        fun handSamplingBounds(camera: LayoutProjection, root: LayoutPose): PixelRect? {
            val face = boundNode("face") ?: return null
            val box = face.colliders.filterIsInstance<LayoutBox>().firstOrNull() ?: return null
            val world = transform(face, root)
            fun project(x: Double, z: Double): LayoutPixel? =
                camera.pointUnclipped(world.point(box.center + LayoutVector(x, 0.0, z)))

            val halfWidth = box.size.x / 2
            val halfHeight = box.size.z / 2
            val ends = listOf(project(0.0, -halfHeight) ?: return null, project(0.0, halfHeight) ?: return null)
                .sortedBy { it.y }
            val angle = Math.toDegrees(atan2(ends[0].x - ends[1].x, ends[1].y - ends[0].y))
            val basis = RotatedRect(0.0, 0.0, 0.0, 0.0, angle)
            val corners = listOf(-halfWidth, halfWidth).flatMap { x ->
                listOf(-halfHeight, halfHeight).map { z -> project(x, z) ?: return null }
            }
            val left = corners.minOf { basis.localX(it.x, it.y) }
            val right = corners.maxOf { basis.localX(it.x, it.y) }
            val top = corners.minOf { basis.localY(it.x, it.y) }
            val bottom = corners.maxOf { basis.localY(it.x, it.y) }
            val (x, y) = basis.point((left + right) / 2, (top + bottom) / 2)
            return RotatedRect(x, y, right - left, bottom - top, angle).roundedPixels()
                .takeIf { it.width > 0 && it.height > 0 }
        }

        fun widgetArea(
            camera: LayoutProjection, name: String, mount: LayoutTransform, pose: LayoutPose? = null,
            root: LayoutPose? = null,
        ): PixelRect? {
            val node = boundNode(name) ?: return null
            val rect = node.widgetRect ?: return null
            val placed = mount * transform(node, root, replacement = pose)
            return camera.project(
                listOf(
                    LayoutVector(rect.left, 0.0, rect.top), LayoutVector(rect.right, 0.0, rect.top),
                    LayoutVector(rect.right, 0.0, rect.bottom), LayoutVector(rect.left, 0.0, rect.bottom),
                ).map(placed::point),
            )?.bounds?.takeIf { it.width > 0 && it.height > 0 }
        }

        private fun inside(node: Node, within: Int?): Boolean =
            within == null || node.index == within || node.parent?.let { inside(nodes[it], within) } == true
    }
    private class Node(val index: Int, json: JsonNode, category: String, actor: Boolean) {
        val widgetRect = json.get("widgetRect")?.let {
            val x = it.path("x").doubleValue()
            val y = it.path("y").doubleValue()
            RelativeRect(x, y, x + it.path("width").doubleValue(), y + it.path("height").doubleValue())
        }
        val parent = json.get("parent")?.takeUnless(JsonNode::isNull)?.intValue()?.also { require(it in 0 until index) }
        private val local = json.path("deviceOverrides").get(category) ?: json

        // Actor.SetCard 和 Init 将直接子节点 RootObject 归一，网格和法术仍使用各自的局部变换。
        val pose = if (actor && parent == 0 && json.path("name").asText() == "RootObject") LayoutPose.IDENTITY else LayoutPose(
            checkNotNull(local.readVector("position")),
            local.path("rotation").let {
                LayoutRotation(
                    it.path("x").doubleValue(),
                    it.path("y").doubleValue(),
                    it.path("z").doubleValue(),
                    it.path("w").doubleValue()
                )
            },
            checkNotNull(local.readVector("scale")),
        )
        val parameters: JsonNode = json.path("parameters")
        val highlightPlane = json.path("highlightPlane").map { checkNotNull(it.vectorOrNull()) }
        val highlightMask = json.path("highlightMask").map { checkNotNull(it.vectorOrNull()) }
        private fun JsonNode.segments() = map { segment -> segment.map { checkNotNull(it.vectorOrNull()) } }
        private val highlightBands = json.get("highlightBands")?.segments()
        private val normalBands = json.get("normalHighlightBands")?.segments()
        private val variants = json.path("highlightVariants").properties().associate { it.key to it.value.segments() }
        fun bands(card: CardModel?): List<List<LayoutVector>>? {
            if (card == null) return highlightBands
            if (card.quest) variants["m_BattlegroundQuestSiloutteTexture"]?.let { return it }
            if (card.elite == null) return highlightBands
            val suffix = if (card.elite) "Unique" else ""
            val prefix = if (card.multiclass) "m_Multiclass" else "m_"
            fun variant(field: String) = variants["$prefix$field$suffix"] ?: variants["m_$field$suffix"]
            if (BannerEnum.RUNE in card.banners) variant("DeathKnightRuneBannerSilhouetteTexture")?.let { return it }
            if (card.banners.any { it != BannerEnum.RUNE }) variant("BannerStaticSilouetteTexture")?.let { return it }
            return if (card.elite) variant("StaticSilouetteTexture") ?: highlightBands else normalBands ?: highlightBands
        }

        val vertices = json.path("vertices").map {
            LayoutVector(it[0].doubleValue(), it[1].doubleValue(), it[2].doubleValue())
        }
        val triangles = json.get("triangles")?.let { indices -> IntArray(indices.size()) { indices[it].intValue() } }
        val colliders: List<LayoutShape> =
            json.path("boxColliders").map {
                val size = checkNotNull(it.readVector("size"))
                LayoutBox(checkNotNull(it.readVector("center")), LayoutVector(abs(size.x), abs(size.y), abs(size.z)))
            } + json.path("sphereColliders").map {
                LayoutSphere(checkNotNull(it.readVector("center")), it.path("radius").doubleValue())
            }
        val camera = json.get("camera")?.let {
            val view = it.path("viewport")
            val orthographic = it.path("orthographic").booleanValue()
            LayoutCamera(
                view.path("x").doubleValue(),
                view.path("y").doubleValue(),
                view.path("width").doubleValue(),
                view.path("height").doubleValue(),
                it.path("near").doubleValue(),
                it.path("far").doubleValue(),
                LayoutProjection.halfHeight(
                    orthographic,
                    it.path("orthographicSize").doubleValue(),
                    it.path("verticalFov").doubleValue()
                ),
                orthographic,
                it.path("lensShift").path("x").doubleValue(),
                it.path("lensShift").path("y").doubleValue(),
            )
        }
    }

    companion object {
        private fun JsonNode.readVector(name: String): LayoutVector? = path(name).vectorOrNull()
        private fun JsonNode.number(name: String): Double? = path(name).takeIf(JsonNode::isNumber)?.doubleValue()
        private fun JsonNode.vectorOrNull(): LayoutVector? = takeIf(JsonNode::isObject)?.let {
            LayoutVector(it.path("x").doubleValue(), it.path("y").doubleValue(), it.path("z").doubleValue())
        }

        private fun JsonNode.deviceValue(category: String): JsonNode = path("values").let { values ->
            val index = path("screens").indexOfFirst { it.asText() == category }
            values.get(index) ?: values.firstOrNull() ?: this
        }
    }
}
