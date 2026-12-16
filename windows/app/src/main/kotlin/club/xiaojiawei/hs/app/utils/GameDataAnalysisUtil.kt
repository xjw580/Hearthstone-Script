package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.replay.replayTurn
import javafx.geometry.Rectangle2D
import javafx.scene.SnapshotParameters
import javafx.scene.canvas.Canvas
import javafx.scene.canvas.GraphicsContext
import javafx.scene.effect.ColorAdjust
import javafx.scene.image.Image
import javafx.scene.paint.*
import javafx.scene.shape.ArcType
import javafx.scene.text.Font
import javafx.scene.text.FontWeight
import javafx.scene.text.TextAlignment
import javafx.scene.text.Text
import javafx.scene.transform.Scale
import kotlin.collections.iterator
import kotlin.math.*

/**
 * 按游戏棋盘位置绘制不可变观测，未公开的身份显示牌背。
 */
object GameDataAnalysisUtil {
    private val turnButton = Rectangle2D(1114.0, 351.0, 136.0, 49.0)
    private val minionEffectImages = arrayOfNulls<Image>(12)
    private val tauntImage by lazy { minionLayer(::drawTaunt) }
    private const val RENDER_CACHE_KEY = "hs.gameBoardRenderCache"
    private val visualTags = listOf("ATK", "HEALTH", "DAMAGE", "DURABILITY", "ARMOR", "COST", "TECH_LEVEL",
        "DIVINE_SHIELD", "WINDFURY", "MEGA_WINDFURY", "TAUNT", "REBORN", "FROZEN", "POISONOUS", "STEALTH",
        "SPELL_SCHOOL", "BACON_IS_POTENTIAL_TRINKET", "BACON_TURNS_LEFT_TO_DISCOVER_TRINKET", "CARDTYPE", "ZONE")

    private class RenderCache {
        val state = GameBoardRenderState()
        val images = GameBoardImageCache()
        var game: Pair<String, Long>? = null
        var background: Image? = null
        var backgroundScale = 0.0
    }

    private data class CardImageKey(
        val cardId: String, val tags: List<String?>, val style: String, val width: Double, val height: Double,
        val artwork: Image?, val active: Boolean, val selected: Boolean, val highlighted: Boolean,
        val name: String, val battlegrounds: Boolean, val rasterScale: Double
    )

    fun clearCache(canvas: Canvas) {
        canvas.properties.remove(RENDER_CACHE_KEY)
    }

    fun endTurnBounds(canvas: Canvas): Rectangle2D {
        val scale = min(canvas.width / 1280, canvas.height / 800)
        return Rectangle2D((canvas.width - 1280 * scale) / 2 + turnButton.minX * scale,
            (canvas.height - 800 * scale) / 2 + (40 + turnButton.minY) * scale,
            turnButton.width * scale, turnButton.height * scale)
    }

    /**
     * 卡牌在画布中的可点击区域，包含扇形手牌的旋转。
     */
    data class CardHit(val entityId: Int, val centerX: Double, val centerY: Double,
                       val width: Double, val height: Double, val angle: Double) {
        fun contains(x: Double, y: Double): Boolean {
            val radians = Math.toRadians(-angle)
            val dx = x - centerX
            val dy = y - centerY
            return abs(dx * cos(radians) - dy * sin(radians)) <= width / 2 &&
                abs(dx * sin(radians) + dy * cos(radians)) <= height / 2
        }
    }

    fun draw(
        snapshot: GameSnapshot?, viewPlayer: Int?, canvas: Canvas, artwork: (String) -> Image?,
        selectedId: Int? = null, highlighted: Set<Int> = emptySet(),
        cardName: (EntitySnapshot) -> String = {
            it.name.takeUnless { name -> name.isBlank() || name.startsWith("UNKNOWN") } ?: it.cardId
        },
        animation: GameBoardAnimator.Scene? = null, selectedIds: Set<Int> = emptySet(),
        endTurnEnabled: Boolean? = null, cardDescription: (EntitySnapshot) -> String = { "" }
    ): List<CardHit> {
        val gc = canvas.graphicsContext2D
        val width = canvas.width
        val height = canvas.height
        gc.clearRect(0.0, 0.0, width, height)
        gc.fill = Color.web("#101928")
        gc.fillRect(0.0, 0.0, width, height)
        if (width <= 0 || height <= 0) return emptyList()
        val scale = min(width / 1280, height / 800)
        val cache = canvas.properties.getOrPut(RENDER_CACHE_KEY) { RenderCache() } as RenderCache
        val game = snapshot?.version?.let { it.sessionId to it.epoch }
        if (cache.game != game) {
            cache.game = game
            cache.state.clear()
            cache.images.clear()
        }
        val rasterScale = ceil(scale * (canvas.scene?.window?.outputScaleX ?: 1.0)).coerceIn(1.0, 3.0)
        val ox = (width - 1280 * scale) / 2
        val oy = (height - 800 * scale) / 2 + 40 * scale
        val hits = mutableListOf<CardHit>()
        gc.save()
        gc.translate(ox, oy)
        gc.scale(scale, scale)
        if (cache.backgroundScale != rasterScale) {
            cache.background = rasterize(1280.0, 720.0, rasterScale) { background(it) }
            cache.backgroundScale = rasterScale
        }
        gc.drawImage(cache.background, 0.0, 0.0, 1280.0, 720.0)
        val frame = snapshot?.let { cache.state.prepare(it, viewPlayer) }
        val players = frame?.players
        if (snapshot == null || players == null) {
            text(gc, when {
                snapshot == null -> "选择日志，查看对局"
                snapshot.gameType == "GT_BATTLEGROUNDS" -> "等待酒馆玩家信息"
                else -> "等待完整的双人对局信息"
            },
                640.0, 350.0, 22.0, "#d5c7ae")
            gc.restore()
            return hits
        }
        val (bottom, top) = players
        val battlegrounds = frame.battlegrounds
        val available = frame.available

        fun card(
            entity: EntitySnapshot, x: Double, y: Double, w: Double, h: Double, style: String,
            angle: Double = 0.0, baseWidth: Double = w, baseHeight: Double = h
        ) {
            if (w <= 0.0 || h <= 0.0) return
            gc.save()
            gc.translate(x, y)
            gc.rotate(angle)
            val key = CardImageKey(
                entity.cardId,
                visualTags.map(entity.tags::get),
                style,
                baseWidth,
                baseHeight,
                entity.cardId.takeIf(String::isNotBlank)?.let(artwork),
                entity.id in available,
                entity.id == selectedId || entity.id in selectedIds,
                entity.id in highlighted,
                if (style == "HAND" && entity.cardId.isNotBlank()) cardName(entity) else "",
                battlegrounds != null,
                rasterScale
            )
            val padding = 32.0
            val image = cache.images.getOrPut(key) {
                rasterize(baseWidth + padding * 2, baseHeight + padding * 2, rasterScale) { layer ->
                    layer.translate(baseWidth / 2 + padding, baseHeight / 2 + padding)
                    drawCard(
                        layer, entity, baseWidth, baseHeight, style, key.artwork,
                        key.active, key.selected, key.highlighted, key.name, key.battlegrounds
                    )
                }
            }
            val sx = w / baseWidth
            val sy = h / baseHeight
            gc.drawImage(
                image, -w / 2 - padding * sx, -h / 2 - padding * sy,
                w + padding * 2 * sx, h + padding * 2 * sy
            )
            gc.restore()
            hits += CardHit(entity.id, ox + x * scale, oy + y * scale, w * scale, h * scale, angle)
        }
        if (battlegrounds != null) {
            val heroes = (listOfNotNull(battlegrounds.hero?.takeIf {
                it.intTag("PLAYER_ID") == bottom && (it.intTag("PLAYER_LEADERBOARD_PLACE") ?: 0) > 0
            }) + snapshot.entities.values.filter {
                it.cardType == CardTypeEnum.HERO && it.zone == ZoneEnum.SETASIDE &&
                    it.intTag("PLAYER_ID")?.let { id -> id > 0 && id != bottom } == true &&
                    (it.intTag("PLAYER_LEADERBOARD_PLACE") ?: 0) > 0
            }).distinctBy { it.intTag("PLAYER_ID") }
                .sortedWith(compareBy<EntitySnapshot> { it.intTag("PLAYER_LEADERBOARD_PLACE")?.takeIf { rank -> rank > 0 } ?: Int.MAX_VALUE }
                    .thenBy { it.intTag("PLAYER_ID") })
            val rowHeight = min(53.0, 424.0 / max(1, heroes.size))
            if (heroes.isNotEmpty()) plaque(gc, 27.0, 151.0, 139.0, rowHeight * heroes.size + 12)
            heroes.forEachIndexed { index, hero ->
                val centerY = 157.0 + (index + 0.5) * rowHeight
                val id = hero.intTag("PLAYER_ID")
                val health = hero.intTag("HEALTH")?.let { (it - hero.damage).coerceAtLeast(0) }
                if (id == bottom || id == battlegrounds.opponentPlayerId) {
                    gc.stroke = Color.web(if (id == bottom) "#68c9ff" else "#ff7168")
                    gc.lineWidth = 2.0
                    gc.strokeRoundRect(31.0, centerY - rowHeight / 2 + 2, 131.0, rowHeight - 4, 8.0, 8.0)
                }
                gc.save()
                if (health == 0) gc.globalAlpha = 0.4
                card(hero, 86.0, centerY, 40.0, rowHeight - 9, "LOBBY_HERO")
                gc.restore()
                text(gc, hero.intTag("PLAYER_LEADERBOARD_PLACE")?.takeIf { it > 0 }?.toString() ?: "?",
                    46.0, centerY + 5, 13.0, "#f2d98e", 22.0)
                text(gc, if (health == 0) "出局" else health?.toString() ?: "?", 134.0, centerY + 5,
                    13.0, if (health == 0) "#8c98a7" else "#f3b7af", 37.0)
            }
        }
        val positions = frame.positions
        val oldPositions = animation?.before?.let { cache.state.prepare(it, viewPlayer).byId }.orEmpty()
        val newPositions = frame.byId
        fun paint(item: BoardCard, alpha: Double = 1.0) {
            gc.save()
            gc.globalAlpha = alpha.coerceIn(0.0, 1.0)
            val base = newPositions[item.entity.id]?.takeIf { it.style == item.style }
                ?: oldPositions[item.entity.id]?.takeIf { it.style == item.style } ?: item
            card(item.entity, item.x, item.y, item.width, item.height, item.style, item.angle, base.width, base.height)
            gc.restore()
        }
        fun tween(a: BoardCard, b: BoardCard, progress: Double): BoardCard {
            val t = progress * progress * (3 - 2 * progress)
            return b.copy(x = a.x + (b.x - a.x) * t, y = a.y + (b.y - a.y) * t,
                width = a.width + (b.width - a.width) * t, height = a.height + (b.height - a.height) * t,
                angle = a.angle + (b.angle - a.angle) * t)
        }
        val preparedAnimation = cache.state.animation(animation)
        val motions = preparedAnimation?.motions.orEmpty()
        val shift = ((animation?.elapsed ?: 220.0) / 220.0).coerceIn(0.0, 1.0)
        positions.filter { it.entity.id !in motions }.forEach { item ->
            paint(oldPositions[item.entity.id]?.let { tween(it, item, shift) } ?: item)
        }
        if (animation != null) {
            for ((id, effects) in motions) {
                val effect = effects.firstOrNull { animation.elapsed < it.delay + it.duration } ?: effects.last()
                val progress = animation.progress(effect)
                val old = oldPositions[id]
                val current = newPositions[id]
                val entity = snapshot.entities[id] ?: old?.entity ?: continue
                when (effect.kind) {
                    GameBoardAnimator.KindEnum.DRAW -> if (current != null) {
                        val lower = entity.isControlledBy(bottom)
                        val origin = current.copy(x = 1218.0, y = if (lower) 520.0 else 276.0,
                            width = 55.0, height = 89.0, angle = 0.0)
                        val pose = tween(origin, current, progress)
                        paint(pose.copy(y = pose.y - sin(progress * PI) * 85))
                    }
                    GameBoardAnimator.KindEnum.PLAY -> if (old != null) {
                        val target = effect.targetId?.let { newPositions[it] ?: oldPositions[it] }
                        val destination = current ?: old.copy(entity = entity, x = target?.x ?: 640.0,
                            y = target?.y ?: 370.0, width = 120.0, height = 160.0, angle = 0.0)
                        val pose = tween(old.copy(entity = entity), destination, progress)
                        paint(pose.copy(y = pose.y - sin(progress * PI) * 45),
                            if (current == null) ((1 - progress) / 0.35).coerceAtMost(1.0) else 1.0)
                    }
                    GameBoardAnimator.KindEnum.ATTACK -> {
                        val origin = old ?: current ?: continue
                        val target = effect.targetId?.let { oldPositions[it] ?: newPositions[it] }
                        if (target == null) { paint(current ?: origin); continue }
                        val travel = when {
                            progress < 0.18 -> -0.06 * progress / 0.18
                            progress < 0.52 -> (progress - 0.18) / 0.34
                            progress < 0.62 -> 1.0
                            else -> (1 - progress) / 0.38
                        }
                        paint(origin.copy(x = origin.x + (target.x - origin.x) * travel * 0.78,
                            y = origin.y + (target.y - origin.y) * travel * 0.78))
                        if (progress in 0.48..0.78) {
                            gc.fill = Color.color(1.0, 0.74, 0.25, (1 - abs(progress - 0.6) / 0.18).coerceIn(0.0, 0.9))
                            val radius = 20 + (progress - 0.48) * 160
                            gc.fillOval(target.x - radius, target.y - radius, radius * 2, radius * 2)
                        }
                    }
                    GameBoardAnimator.KindEnum.APPEAR -> if (current != null) {
                        val growth = 0.65 + 0.35 * progress
                        paint(current.copy(width = current.width * growth, height = current.height * growth), progress)
                    }
                    GameBoardAnimator.KindEnum.VANISH -> if (old != null) {
                        paint(old.copy(y = old.y - progress * 25, width = old.width * (1 - progress * 0.2),
                            height = old.height * (1 - progress * 0.2)), 1 - progress)
                    }
                    else -> Unit
                }
            }
            preparedAnimation?.transientEffects.orEmpty()
                .forEach { effect ->
                    if (animation.elapsed < effect.delay || animation.elapsed >= effect.delay + effect.duration) return@forEach
                    val pose = newPositions[effect.entityId] ?: oldPositions[effect.entityId] ?: return@forEach
                    val t = animation.progress(effect)
                    gc.save()
                    gc.globalAlpha = (1 - t * t).coerceIn(0.0, 1.0)
                    if (effect.kind == GameBoardAnimator.KindEnum.POWER) {
                        gc.stroke = Color.web("#8ad8ff")
                        gc.lineWidth = 5.0 * (1 - t)
                        gc.strokeOval(pose.x - 42 - t * 40, pose.y - 42 - t * 40, 84 + t * 80, 84 + t * 80)
                    } else {
                        gc.font = Font.font("Microsoft YaHei UI", FontWeight.BOLD, 34.0)
                        gc.textAlign = TextAlignment.CENTER
                        val label = if (effect.kind == GameBoardAnimator.KindEnum.HEAL) "+${effect.amount}" else "-${effect.amount}"
                        gc.stroke = Color.web("#201723")
                        gc.lineWidth = 4.0
                        gc.strokeText(label, pose.x, pose.y - 12 - t * 55)
                        gc.fill = Color.web(if (effect.kind == GameBoardAnimator.KindEnum.HEAL) "#96ff98" else "#ffdf83")
                        gc.fillText(label, pose.x, pose.y - 12 - t * 55)
                    }
                    gc.restore()
                }
        }
        for ((player, lower) in listOf(top to false, bottom to true)) {
            val playerEntity = player?.let { id -> snapshot.entities.values.firstOrNull { it.tags["PLAYER_ID"] == id.toString() } }
            val playerName = if (battlegrounds != null && !lower) {
                when (battlegrounds.phase) {
                    BattlegroundsView.PhaseEnum.RECRUIT -> "酒馆"
                    BattlegroundsView.PhaseEnum.COMBAT -> battlegrounds.opponentPlayerId?.let { "对手 · 玩家 $it" } ?: "战斗对手"
                    else -> "酒馆战棋"
                }
            } else playerEntity?.name?.takeIf { it.isNotBlank() && it != "UNKNOWN HUMAN PLAYER" } ?: "玩家 $player"
            plaque(gc, 35.0, if (lower) 603.0 else 79.0, 228.0, 34.0)
            text(gc, playerName, 149.0, if (lower) 626.0 else 102.0, 15.0, "#e6d6b3", 210.0)
            if (battlegrounds == null) {
                mana(gc, playerEntity, if (lower) 671.0 else 47.0)
                deck(gc, snapshot.entities.values.count { player != null && it.isControlledBy(player) && it.zone == ZoneEnum.DECK }, if (lower) 476.0 else 232.0)
            } else if (lower) {
                plaque(gc, 976.0, 652.0, 241.0, 35.0)
                text(gc, "金币 ${battlegrounds.gold} · 酒馆 ${battlegrounds.tavernTier.takeIf { it > 0 } ?: "?"} 星",
                    1096.0, 676.0, 17.0, "#f2d98e", 220.0)
                if (battlegrounds.phase == BattlegroundsView.PhaseEnum.RECRUIT) {
                    battlegrounds.opponentPlayerId?.let {
                        text(gc, "下一位对手 · 玩家 $it", 149.0, 135.0, 13.0, "#e6d6b3", 210.0)
                    }
                }
            }
        }
        plaque(gc, turnButton.minX, turnButton.minY, turnButton.width, turnButton.height)
        if (endTurnEnabled == true) {
            gc.fill = Color.web("#467b25")
            gc.fillRoundRect(turnButton.minX + 3, turnButton.minY + 3,
                turnButton.width - 6, turnButton.height - 6, 10.0, 10.0)
            gc.stroke = Color.web("#79d94c")
            gc.lineWidth = 3.0
            gc.strokeRoundRect(turnButton.minX, turnButton.minY, turnButton.width, turnButton.height, 10.0, 10.0)
        }
        val activePlayer = snapshot.currentPlayerId
        val phase = when (battlegrounds?.phase) {
            BattlegroundsView.PhaseEnum.HERO_SELECTION -> "选择英雄"
            BattlegroundsView.PhaseEnum.RECRUIT -> "招募阶段"
            BattlegroundsView.PhaseEnum.COMBAT -> "战斗阶段"
            BattlegroundsView.PhaseEnum.FINISHED -> "对局结束"
            BattlegroundsView.PhaseEnum.UNKNOWN -> "等待阶段"
            null -> if (activePlayer == null) "等待回合" else "玩家 $activePlayer 回合"
        }
        val turnText = if (endTurnEnabled != null && battlegrounds == null) {
            when (activePlayer) {
                bottom -> "结束回合"
                null -> phase
                else -> "对方回合"
            }
        } else if (endTurnEnabled == true) "结束回合" else phase
        text(gc, turnText, 1182.0, 381.0, 15.0, "#f2d98e", 125.0)
        text(gc, "第 ${snapshot.replayTurn ?: "?"} 回合", 1182.0, 418.0, 12.0, "#b9a782")

        val heroChoice = battlegrounds?.takeIf { it.phase == BattlegroundsView.PhaseEnum.HERO_SELECTION }?.heroChoice
        val offers = snapshot.choices.values.filter { it.status == ChoiceStatusEnum.OFFERED &&
            (it.metadata.visibility == ChoiceVisibilityEnum.SHOWN ||
                (it == heroChoice && it.metadata.visibility == ChoiceVisibilityEnum.UNKNOWN)) }
        val choices = offers.flatMap { it.offeredEntityIds }.distinct()
        // 选择卡牌在独立展示层绘制，不改变它们实际所在的区域。
        if (choices.isNotEmpty()) {
            val candidates = choices.map { snapshot.entities[it] ?: EntitySnapshot(it, null, "", emptyMap()) }
            if (candidates.isNotEmpty()) {
                val hasDarkGifts = candidates.any { it.darkGiftEntityId != null }
                val spacing = min(if (hasDarkGifts) 220.0 else 125.0, 660.0 / candidates.size)
                val descriptionFont = Font.font("Microsoft YaHei UI", 14.0)
                val descriptions = candidates.map { candidate ->
                    val gift = candidate.darkGiftEntityId?.let(snapshot.entities::get)
                    gift?.let { wrappedLines(cardDescription(it), spacing - 24.0, descriptionFont) }.orEmpty()
                }
                val descriptionHeight = descriptions.maxOf { it.size } * 19.0
                gc.fill = Color.color(0.04, 0.06, 0.1, 0.84)
                gc.fillRoundRect(280.0, 235.0, 720.0, 260.0 + descriptionHeight, 24.0, 24.0)
                val owner = offers.map { it.playerId }.distinct().singleOrNull()
                val choiceName = if (heroChoice != null && heroChoice in offers) "选择英雄" else "选择"
                text(gc, owner?.let { "玩家 $it · $choiceName" } ?: choiceName, 640.0, 266.0, 18.0, "#f1d59a")
                val cardWidth = min(108.0, spacing * 0.86)
                candidates.forEachIndexed { index, entity ->
                    val x = 640.0 + (index - (candidates.size - 1) / 2.0) * spacing
                    card(entity, x, 377.0, cardWidth, cardWidth * 166 / 108, "HAND")
                    entity.darkGiftEntityId?.let { giftId ->
                        val gift = snapshot.entities[giftId]
                        text(gc, gift?.let(cardName) ?: "等待黑暗之赐", x, 482.0, 12.0, "#d9b1f2", spacing - 8.0)
                        gc.font = descriptionFont
                        gc.fill = Color.web("#e4dfeb")
                        descriptions[index].forEachIndexed { line, description ->
                            gc.fillText(description, x, 503.0 + line * 19.0)
                        }
                    }
                }
            }
        }
        gc.restore()
        return hits
    }


    /**
     * 使用逻辑棋盘坐标计算卡牌位置，绘制与动画共享同一布局。
     */
    data class BoardCard(val entity: EntitySnapshot, val x: Double, val y: Double, val width: Double,
                         val height: Double, val style: String, val angle: Double = 0.0)

    fun playerIds(snapshot: GameSnapshot): List<Int> = snapshot.entities.values
        .filter { snapshot.gameType != "GT_BATTLEGROUNDS" ||
            (it.cardType == CardTypeEnum.PLAYER && it.booleanTag("BACON_DUMMY_PLAYER") != true) }
        .mapNotNull { it.intTag("PLAYER_ID")?.takeIf { id -> id > 0 } }.distinct().sorted()

    private fun boardPlayers(snapshot: GameSnapshot, viewPlayer: Int?): Pair<Int, Int?>? {
        val players = playerIds(snapshot)
        val bottom = viewPlayer?.takeIf { it in players } ?: players.firstOrNull() ?: return null
        if (snapshot.gameType == "GT_BATTLEGROUNDS") return bottom to snapshot.battlegrounds(bottom).bartender?.playerId
        if (players.size != 2) return null
        return bottom to players.single { it != bottom }
    }

    fun layout(snapshot: GameSnapshot, viewPlayer: Int?): List<BoardCard> {
        val (bottom, top) = boardPlayers(snapshot, viewPlayer) ?: return emptyList()
        val battlegrounds = snapshot.takeIf { it.gameType == "GT_BATTLEGROUNDS" }?.battlegrounds(bottom)
        val result = mutableListOf<BoardCard>()
        fun cards(player: Int, zone: String, types: Set<String>? = null) = snapshot.entities.values
            .filter { it.isControlledBy(player) && it.zone == ZoneEnum.fromTag(zone) &&
                it.cardType != CardTypeEnum.ENCHANTMENT && (types == null || it.cardType.name in types) }
            .sortedWith(compareBy<EntitySnapshot> { it.tags["ZONE_POSITION"]?.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.id })


        fun place(entity: EntitySnapshot, x: Double, y: Double, w: Double, h: Double, style: String, angle: Double = 0.0) {
            result += BoardCard(entity, x, y, w, h, style, angle)
        }
        for ((player, lower) in listOf(top to false, bottom to true)) {
            if (player == null) continue
            val heroY = if (lower) 574.0 else 153.0
            val heroCandidates = battlegrounds?.takeIf { it.phase == BattlegroundsView.PhaseEnum.HERO_SELECTION }
                ?.heroChoice?.offeredEntityIds.orEmpty()
            val hand = if (battlegrounds != null && !lower) emptyList() else cards(player, "HAND").filter { it.id !in heroCandidates }
            val spacing = min(if (lower) 85.0 else 58.0, 690.0 / max(1, hand.size))
            hand.forEachIndexed { index, entity ->
                val offset = index - (hand.size - 1) / 2.0
                val angle = if (lower) offset * 3.0 else -offset * 2.0
                val y = if (lower) 737.0 + abs(offset) * 3.0 else -32.0 - abs(offset) * 2.0
                place(entity, 640.0 + offset * spacing, y, if (lower) 106.0 else 80.0,
                    if (lower) 150.0 else 128.0, "HAND", angle)
            }
            val hero = if (battlegrounds?.phase == BattlegroundsView.PhaseEnum.COMBAT && !lower)
                battlegrounds.opponentHero else cards(player, "PLAY", setOf("HERO")).firstOrNull()
            hero?.let {
                place(it, 640.0, heroY, 120.0, 136.0, "HERO")
            }
            cards(player, "PLAY", setOf("HERO_POWER")).firstOrNull()?.let {
                place(it, 790.0, heroY + 5, 88.0, 88.0, "POWER")
            }
            cards(player, "PLAY", setOf("WEAPON")).firstOrNull()?.let {
                place(it, 494.0, heroY + 7, 75.0, 90.0, "WEAPON")
            }
            if (battlegrounds != null && (lower || battlegrounds.phase == BattlegroundsView.PhaseEnum.COMBAT)) {
                cards(player, "PLAY", setOf("BATTLEGROUND_TRINKET"))
                    .sortedWith(compareBy<EntitySnapshot> { it.intTag("TAG_SCRIPT_DATA_NUM_6") ?: Int.MAX_VALUE }.thenBy { it.id })
                    .forEachIndexed { index, entity ->
                        place(entity, 535.0 - index * 74, heroY + 4, 60.0, 60.0, "TRINKET")
                    }
            }
            val board = if (battlegrounds != null && !lower && battlegrounds.phase == BattlegroundsView.PhaseEnum.RECRUIT)
                battlegrounds.shop else cards(player, "PLAY", setOf("MINION", "LOCATION"))
            val boardSpacing = min(116.0, 840.0 / max(1, board.size))
            board.forEachIndexed { index, entity ->
                place(entity, 640.0 + (index - (board.size - 1) / 2.0) * boardSpacing,
                    if (lower) 435.0 else 305.0, min(94.0, boardSpacing - 8), 116.0,
                    if (entity.cardType == CardTypeEnum.BATTLEGROUND_SPELL) "HAND" else "MINION")
            }
            val secrets = cards(player, "SECRET")
            secrets.forEachIndexed { index, entity ->
                place(entity, 559.0 - index * 34, heroY - 43, 28.0, 38.0, "SECRET")
            }

        }
        return result
    }

    private fun rasterize(width: Double, height: Double, scale: Double, paint: (GraphicsContext) -> Unit): Image {
        val layer = Canvas(width, height)
        paint(layer.graphicsContext2D)
        return layer.snapshot(SnapshotParameters().apply {
            fill = Color.TRANSPARENT
            transform = Scale(scale, scale)
        }, null)
    }

    private fun background(gc: GraphicsContext) {
        gc.fill = LinearGradient(0.0, 0.0, 1.0, 1.0, true, CycleMethod.NO_CYCLE,
            Stop(0.0, Color.web("#1d344e")), Stop(0.5, Color.web("#101d30")), Stop(1.0, Color.web("#27425d")))
        gc.fillRect(0.0, 0.0, 1280.0, 720.0)
        gc.fill = Color.web("#101a29")
        gc.fillRoundRect(70.0, 78.0, 1140.0, 584.0, 150.0, 150.0)
        gc.fill = LinearGradient(0.0, 0.0, 0.0, 1.0, true, CycleMethod.NO_CYCLE,
            Stop(0.0, Color.web("#7c684e")), Stop(0.45, Color.web("#3c302d")), Stop(1.0, Color.web("#8f7250")))
        gc.fillRoundRect(86.0, 95.0, 1108.0, 546.0, 150.0, 150.0)
        gc.stroke = Color.web("#b89b67")
        gc.lineWidth = 2.0
        gc.strokeRoundRect(98.0, 106.0, 1084.0, 523.0, 140.0, 140.0)
        gc.fill = RadialGradient(0.0, 0.0, 0.5, 0.5, 0.7, true, CycleMethod.NO_CYCLE,
            Stop(0.0, Color.web("#a99c8c")), Stop(0.65, Color.web("#817d80")), Stop(1.0, Color.web("#575768")))
        gc.beginPath()
        gc.moveTo(160.0, 189.0)
        gc.quadraticCurveTo(340.0, 139.0, 482.0, 176.0)
        gc.quadraticCurveTo(640.0, 236.0, 798.0, 176.0)
        gc.quadraticCurveTo(970.0, 139.0, 1120.0, 189.0)
        gc.lineTo(1140.0, 515.0)
        gc.quadraticCurveTo(960.0, 597.0, 798.0, 550.0)
        gc.quadraticCurveTo(640.0, 489.0, 482.0, 550.0)
        gc.quadraticCurveTo(310.0, 597.0, 140.0, 515.0)
        gc.closePath()
        gc.fill()
        gc.stroke = Color.web("#c0aa87")
        gc.lineWidth = 5.0
        gc.stroke()
        gc.stroke = Color.color(0.26, 0.24, 0.29, 0.30)
        gc.lineWidth = 1.5
        gc.strokeLine(148.0, 370.0, 1135.0, 370.0)
        for (index in 0..8) {
            val x = 195.0 + index * 105
            gc.strokeLine(x, 370.0, x + 28, 365.0 + (index % 3) * 5)
        }
        for ((x, y) in listOf(145.0 to 143.0, 1129.0 to 144.0, 144.0 to 586.0, 1128.0 to 585.0)) {
            gc.fill = Color.web("#263d52")
            gc.fillOval(x - 41, y - 41, 82.0, 82.0)
            gc.stroke = Color.web("#aa8e5e")
            gc.lineWidth = 4.0
            gc.strokeOval(x - 37, y - 37, 74.0, 74.0)
            gc.fill = Color.web("#65a5be")
            gc.fillPolygon(doubleArrayOf(x, x + 16, x, x - 16), doubleArrayOf(y - 23, y, y + 23, y), 4)
        }
    }

    private fun drawCard(gc: GraphicsContext, entity: EntitySnapshot, w: Double, h: Double, style: String,
                         image: Image?, active: Boolean, selected: Boolean, highlighted: Boolean, name: String,
                         battlegrounds: Boolean) {
        val x = -w / 2
        val y = -h / 2
        val trinketTurns = if (style == "TRINKET" && entity.booleanTag("BACON_IS_POTENTIAL_TRINKET") == true)
            entity.intTag("BACON_TURNS_LEFT_TO_DISCOVER_TRINKET") else null
        val trinketLocked = trinketTurns != null && trinketTurns > 0
        val oval = style in setOf("MINION", "POWER", "WEAPON", "SECRET", "TRINKET")
        gc.fill = Color.color(0.0, 0.0, 0.0, 0.4)
        if (oval) gc.fillOval(x + 3, y + 5, w + 4, h + 4)
        else gc.fillRoundRect(x + 3, y + 5, w + 4, h + 4, 14.0, 14.0)
        if (style == "MINION" && entity.isTaunt) drawMinionLayer(gc, tauntImage, w, h)
        val border = when {
            selected -> "#8cd5ff"
            highlighted -> "#ffe19b"
            active -> "#79d94c"
            trinketLocked -> "#7c8792"
            trinketTurns == 0 -> "#79d94c"
            style == "TRINKET" -> if (entity.intTag("SPELL_SCHOOL") == 12) "#d2ac62" else "#b8c6d5"
            else -> if (style == "HERO" || style == "POWER") "#ba9957" else "#9c927e"
        }
        gc.fill = Color.web(border)
        if (oval) gc.fillOval(x - 4, y - 4, w + 8, h + 8)
        else gc.fillRoundRect(x - 4, y - 4, w + 8, h + 8, 19.0, 19.0)
        gc.save()
        gc.beginPath()
        if (oval) {
            gc.moveTo(w / 2, 0.0)
            gc.arc(0.0, 0.0, w / 2, h / 2, 0.0, 360.0)
        } else if (style == "HERO") {
            gc.moveTo(x, -y)
            gc.lineTo(x, y + h * 0.35)
            gc.quadraticCurveTo(x, y + 10, 0.0, y)
            gc.quadraticCurveTo(-x, y + 10, -x, y + h * 0.35)
            gc.lineTo(-x, -y)
        } else gc.rect(x, y, w, h)
        gc.closePath()
        gc.clip()
        if (trinketLocked) gc.setEffect(ColorAdjust(0.0, -1.0, -0.35, 0.0))
        gc.fill = Color.web("#253b51")
        gc.fillRect(x, y, w, h)
        if (image != null) {
            val factor = max(w / image.width, h / image.height)
            val sw = w / factor
            val sh = h / factor
            gc.drawImage(image, (image.width - sw) / 2, (image.height - sh) / 2, sw, sh, x, y, w, h)
        } else if (entity.cardId.isBlank()) {
            gc.stroke = Color.web("#b39860")
            gc.lineWidth = 2.5
            gc.strokePolygon(doubleArrayOf(0.0, w * 0.34, 0.0, -w * 0.34),
                doubleArrayOf(-h * 0.38, 0.0, h * 0.38, 0.0), 4)
            gc.strokeOval(-w * 0.18, -w * 0.18, w * 0.36, w * 0.36)
        }
        if (image != null || entity.cardId.isNotBlank()) {
            gc.fill = LinearGradient(0.0, 0.0, 0.0, 1.0, true, CycleMethod.NO_CYCLE,
                Stop(0.0, Color.TRANSPARENT), Stop(0.65, Color.TRANSPARENT), Stop(1.0, Color.color(0.04, 0.06, 0.1, 0.9)))
            gc.fillRect(x, y, w, h)
        }
        gc.restore()
        val known = entity.cardId.isNotBlank()
        if (style == "MINION") minionEffects(entity)?.let { drawMinionLayer(gc, it, w, h) }
        if (style == "TRINKET") {
            val size = when (entity.intTag("SPELL_SCHOOL")) { 11 -> "小"; 12 -> "大"; else -> "" }
            text(gc, size, x + 5, y + 10, 13.0, "#fff0bc", 20.0)
            if (trinketLocked) {
                gc.stroke = Color.web("#d1d8df")
                gc.lineWidth = 2.5
                gc.strokeArc(-6.0, -10.0, 12.0, 16.0, 0.0, 180.0, ArcType.OPEN)
                gc.fill = Color.web("#d1d8df")
                gc.fillRoundRect(-9.0, -3.0, 18.0, 14.0, 4.0, 4.0)
            }
            if (trinketTurns != null && trinketTurns >= 0) {
                text(gc, if (trinketLocked) "${trinketTurns}回合" else "待选择", 0.0, h / 2 + 16, 12.0,
                    if (trinketLocked) "#c0c8d0" else "#b2f391", w + 12)
            }
        }
        if (known && style == "HAND") {
            gc.fill = Color.web("#b6a17b")
            gc.fillRoundRect(x - 1, -20.0, w + 2, 22.0, 4.0, 4.0)
            text(gc, if (name.length > 9) name.take(8) + "…" else name, 0.0, -5.0, 11.0, "#211d1b", w - 5)
        }
        if (style in setOf("HAND", "POWER") && known) badge(gc, x + 5, y + 9, entity.tags["COST"] ?: "?", "#226da7", 17.0)
        if (style in setOf("MINION", "HERO", "WEAPON") && known) {
            val attack = entity.tags["ATK"]
            if (style != "HERO" || (attack?.toIntOrNull() ?: 0) > 0)
                badge(gc, x + 7, h / 2 - 3, attack ?: "?", "#a17826", 16.0)
            val health = if (style == "WEAPON") entity.tags["DURABILITY"]?.toIntOrNull()
                else entity.tags["HEALTH"]?.toIntOrNull()
            val damage = entity.damage
            badge(gc, w / 2 - 6, h / 2 - 3, health?.let { (it - damage).coerceAtLeast(0).toString() } ?: "?",
                if (damage > 0) "#9d2529" else "#7f3232", 17.0)
            val armor = entity.armor
            if (armor > 0) badge(gc, w / 2 + 2, h / 2 - 39, armor.toString(), "#58768c", 15.0)
        }
        val tier = if (battlegrounds && known && entity.cardType in setOf(CardTypeEnum.MINION, CardTypeEnum.BATTLEGROUND_SPELL))
            entity.intTag("TECH_LEVEL")?.takeIf { it > 0 } else null
        if (tier != null) {
            val right = w / 2 + 2
            val tierTop = y + if (entity.zone == ZoneEnum.HAND) 30 else 0
            gc.fill = Color.web("#692b79")
            gc.stroke = Color.web("#d2ac62")
            gc.lineWidth = 1.5
            val xs = doubleArrayOf(right - 32, right, right, right - 16, right - 32)
            val ys = doubleArrayOf(tierTop - 6, tierTop - 6, tierTop + 15, tierTop + 21, tierTop + 15)
            gc.fillPolygon(xs, ys, 5)
            gc.strokePolygon(xs, ys, 5)
            text(gc, "$tier★", right - 16, tierTop + 10, 12.0, "#ffe19b", 28.0)
        }
        val flags = listOf("冻结" to entity.isFrozen,
            "剧毒" to entity.isPoisonous, "潜行" to entity.isStealth).filter { it.second }
        if (flags.isNotEmpty() && style == "MINION")
            text(gc, flags.joinToString(" ") { it.first }, 0.0, y - 9, 10.0, "#fff0bc", w + 30)
    }

    private fun minionEffects(entity: EntitySnapshot): Image? {
        val key = (if (entity.isDivineShield) 1 else 0) + (if (entity.isReborn) 2 else 0) +
                when {
                    entity.isMegaWindfury -> 8
                    entity.isWindfury -> 4
                    else -> 0
                }
        if (key == 0) return null
        return minionEffectImages[key] ?: minionLayer { drawMinionEffects(it, entity) }
            .also { minionEffectImages[key] = it }
    }

    private fun minionLayer(paint: (GraphicsContext) -> Unit): Image {
        val canvas = Canvas(140.0, 160.0)
        canvas.graphicsContext2D.translate(70.0, 80.0)
        paint(canvas.graphicsContext2D)
        val parameters = SnapshotParameters().apply {
            fill = Color.TRANSPARENT
            transform = Scale(3.0, 3.0)
        }
        return canvas.snapshot(parameters, null)
    }

    private fun drawMinionLayer(gc: GraphicsContext, image: Image, w: Double, h: Double) {
        gc.drawImage(image, -w * 0.7, -h * 2 / 3, w * 1.4, h * 4 / 3)
    }

    private fun drawTaunt(gc: GraphicsContext) {
        gc.save()
        gc.beginPath()
        gc.moveTo(-54.0, -57.0)
        gc.quadraticCurveTo(0.0, -72.0, 54.0, -57.0)
        gc.lineTo(51.0, 18.0)
        gc.quadraticCurveTo(43.0, 47.0, 0.0, 70.0)
        gc.quadraticCurveTo(-43.0, 47.0, -51.0, 18.0)
        gc.closePath()
        gc.fill = LinearGradient(
            0.0, 0.0, 1.0, 0.0, true, CycleMethod.NO_CYCLE,
            Stop(0.0, Color.web("#526170")), Stop(0.2, Color.web("#c5d3db")),
            Stop(0.5, Color.web("#657786")), Stop(0.8, Color.web("#d8e4e9")),
            Stop(1.0, Color.web("#465563"))
        )
        gc.fill()
        gc.stroke = Color.web("#263643")
        gc.lineWidth = 5.0
        gc.stroke()
        gc.stroke = Color.web("#e1e8e8")
        gc.lineWidth = 2.0
        gc.stroke()
        gc.restore()
    }

    private fun drawMinionEffects(gc: GraphicsContext, entity: EntitySnapshot) {
        gc.save()
        if (entity.isReborn) {
            for (width in listOf(12.0, 7.0, 2.0)) {
                gc.stroke = Color.web("#51f4ff", if (width == 2.0) 0.95 else 0.18)
                gc.lineWidth = width
                gc.strokeOval(-52.0, -62.0, 104.0, 124.0)
            }
            gc.stroke = Color.web("#dcffff")
            gc.lineWidth = 2.0
            gc.strokeArc(-52.0, -62.0, 104.0, 124.0, 25.0, 105.0, ArcType.OPEN)
            gc.strokeArc(-52.0, -62.0, 104.0, 124.0, 205.0, 105.0, ArcType.OPEN)
        }
        if (entity.isDivineShield) {
            gc.fill = RadialGradient(
                0.0, 0.0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                Stop(0.0, Color.web("#fff9bd", 0.04)), Stop(0.72, Color.web("#ffe879", 0.12)),
                Stop(0.9, Color.web("#ffe879", 0.3)), Stop(1.0, Color.web("#fff3a1", 0.55))
            )
            gc.fillOval(-55.0, -66.0, 110.0, 132.0)
            for (width in listOf(10.0, 5.0, 1.8)) {
                gc.stroke = Color.web("#ffe478", if (width == 1.8) 0.95 else 0.2)
                gc.lineWidth = width
                gc.strokeOval(-55.0, -66.0, 110.0, 132.0)
            }
            gc.stroke = Color.web("#fffce0", 0.9)
            gc.lineWidth = 2.5
            gc.strokeArc(-48.0, -59.0, 96.0, 118.0, 45.0, 83.0, ArcType.OPEN)
            gc.strokeArc(-48.0, -59.0, 96.0, 118.0, 230.0, 48.0, ArcType.OPEN)
        }
        if (entity.isWindfury || entity.isMegaWindfury) {
            for (side in listOf(-1.0, 1.0)) {
                gc.save()
                gc.scale(side, side)
                for (index in 0 until if (entity.isMegaWindfury) 3 else 2) {
                    val offset = index * 9.0
                    gc.beginPath()
                    gc.moveTo(-40.0, 30.0 - offset)
                    gc.bezierCurveTo(-72.0, 4.0 - offset, -58.0, -40.0 - offset, -18.0, -43.0 - offset)
                    gc.bezierCurveTo(2.0, -45.0 - offset, 5.0, -30.0 - offset, -9.0, -29.0 - offset)
                    gc.stroke = Color.web("#d4f4ee", 0.2)
                    gc.lineWidth = 7.0
                    gc.stroke()
                    gc.stroke = Color.web("#effff8", 0.85)
                    gc.lineWidth = 1.8
                    gc.stroke()
                }
                gc.restore()
            }
        }
        gc.restore()
    }

    private fun badge(gc: GraphicsContext, x: Double, y: Double, value: String, color: String, radius: Double) {
        gc.fill = Color.web("#161a23")
        gc.fillOval(x - radius - 2, y - radius - 2, radius * 2 + 4, radius * 2 + 4)
        gc.fill = Color.web(color)
        gc.fillOval(x - radius, y - radius, radius * 2, radius * 2)
        text(gc, value, x, y + 7, 21.0, "#ffffff", radius * 2)
    }

    private fun plaque(gc: GraphicsContext, x: Double, y: Double, w: Double, h: Double) {
        gc.fill = Color.web("#17283a")
        gc.fillRoundRect(x, y, w, h, 12.0, 12.0)
        gc.stroke = Color.web("#8e7c5b")
        gc.lineWidth = 2.0
        gc.strokeRoundRect(x, y, w, h, 12.0, 12.0)
    }

    private fun mana(gc: GraphicsContext, player: EntitySnapshot?, y: Double) {
        val total = player?.tags?.get("RESOURCES")?.toIntOrNull()
        val used = player?.tags?.get("RESOURCES_USED")?.toIntOrNull() ?: 0
        val temporary = player?.tags?.get("TEMP_RESOURCES")?.toIntOrNull() ?: 0
        val available = total?.let { (it + temporary - used).coerceAtLeast(0) }
        plaque(gc, 976.0, y - 19, 241.0, 35.0)
        text(gc, "${available ?: "?"}/${total ?: "?"}", 1008.0, y + 5, 17.0, "#e3f3ff")
        for (index in 0 until min(total ?: 0, 10)) {
            val x = 1041.0 + index * 17
            gc.fill = Color.web(if (index < (available ?: 0)) "#5eaff2" else "#34485c")
            gc.fillPolygon(doubleArrayOf(x, x + 8, x, x - 8), doubleArrayOf(y - 11, y, y + 11, y), 4)
            gc.stroke = Color.web("#94bfd8")
            gc.lineWidth = 1.0
            gc.strokePolygon(doubleArrayOf(x, x + 8, x, x - 8), doubleArrayOf(y - 11, y, y + 11, y), 4)
        }
    }

    private fun deck(gc: GraphicsContext, count: Int, y: Double) {
        for (index in 3 downTo 0) {
            gc.fill = Color.web(if (index == 0) "#253e57" else "#a18e67")
            gc.fillRoundRect(1190.0 + index * 3, y + index * 2, 55.0, 89.0, 8.0, 8.0)
            gc.stroke = Color.web("#b9a16d")
            gc.lineWidth = 2.0
            gc.strokeRoundRect(1190.0 + index * 3, y + index * 2, 55.0, 89.0, 8.0, 8.0)
        }
        text(gc, count.toString(), 1218.0, y + 52, 25.0, "#f2dfb2")
    }

    private fun wrappedLines(value: String, width: Double, font: Font): List<String> {
        if (value.isBlank()) return emptyList()
        val measure = Text().apply { this.font = font }
        return buildList {
            for (paragraph in value.lineSequence()) {
                var line = ""
                for (character in paragraph) {
                    measure.text = line + character
                    if (line.isNotEmpty() && measure.layoutBounds.width > width) {
                        add(line)
                        line = ""
                    }
                    line += character
                }
                add(line)
            }
        }
    }

    private fun text(
        gc: GraphicsContext,
        value: String,
        x: Double,
        y: Double,
        size: Double,
        color: String,
        maxWidth: Double = 500.0
    ) {
        gc.textAlign = TextAlignment.CENTER
        gc.font = Font.font("Microsoft YaHei UI", FontWeight.BOLD, size)
        gc.fill = Color.web(color)
        gc.fillText(value, x, y, maxWidth)
    }
}
