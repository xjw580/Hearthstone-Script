package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.log.ProtocolEvent
import java.util.ArrayDeque

/**
 * 按日志顺序播放棋盘状态变化，不改写对局快照。
 * @author 肖嘉威
 * @date 2026/11/7 12:57
 */
class GameBoardAnimator(
    private val maxPendingScenes: Int = 32,
    private val maxPendingMillis: Double = 2000.0,
) {
    init {
        require(maxPendingScenes > 0)
        require(maxPendingMillis.isFinite() && maxPendingMillis > 0)
    }

    enum class KindEnum { DRAW, PLAY, ATTACK, DAMAGE, HEAL, APPEAR, VANISH, POWER, SHIFT }

    data class Effect(
        val kind: KindEnum,
        val entityId: Int,
        val targetId: Int? = null,
        val amount: Int = 0,
        val delay: Double = 0.0,
        val duration: Double = 420.0,
    )

    class Scene(val before: GameSnapshot, val after: GameSnapshot, val effects: List<Effect>) {
        var elapsed: Double = 0.0
            internal set
        val duration: Double = effects.maxOfOrNull { it.delay + it.duration } ?: 0.0
        fun progress(effect: Effect): Double = ((elapsed - effect.delay) / effect.duration).coerceIn(0.0, 1.0)
    }

    private val queue = ArrayDeque<Scene>()
    private var received: GameSnapshot? = null
    private val seenActions = mutableSetOf<Pair<String, Long>>()
    private val playTargets = mutableMapOf<Int, Int?>()
    private var pendingAttackId: Int? = null
    private var proposedAttackerId: Int? = null
    var snapshot: GameSnapshot? = null
        private set
    var scene: Scene? = null
        private set
    val running: Boolean get() = scene != null
    internal val pendingScenes: Int get() = queue.size + if (running) 1 else 0
    internal val pendingMillis: Double
        get() = queue.sumOf { it.duration } + (scene?.let { it.duration - it.elapsed } ?: 0.0)

    fun reset(next: GameSnapshot?) {
        queue.clear()
        seenActions.clear()
        playTargets.clear()
        pendingAttackId = null
        proposedAttackerId = null
        scene = null
        received = next
        snapshot = next
    }

    /**
     * 实时模式超出待播预算时追赶最新状态；回放模式在空闲时接收下一帧。
     * 回放的超长单帧等比缩短至时长上限，保留全部效果；忙碌时返回 false，且不消费输入。
     */
    fun submit(
        next: GameSnapshot?,
        events: List<ProtocolEvent>,
        animate: Boolean = true,
        catchUp: Boolean = true
    ): Boolean {
        val before = received
        if (!animate || before == null || next == null ||
            before.version.sessionId != next.version.sessionId || before.version.epoch != next.version.epoch ||
            next.version.revision < before.version.revision ||
            before.syncStatus in setOf(SyncStatusEnum.DESYNCHRONIZED, SyncStatusEnum.RECOVERING) ||
            next.syncStatus in setOf(SyncStatusEnum.DESYNCHRONIZED, SyncStatusEnum.RECOVERING)
        ) {
            reset(next)
            return true
        }
        if (!catchUp && running) return false
        received = next
        val effects = mutableListOf<Effect>()
        var attackDelay = 0.0
        events.forEach { event ->
            when (event) {
                is ProtocolEvent.BlockStarted -> {
                    if (!seenActions.add(event.record.source to event.record.sequence)) return@forEach
                    val id = event.entity?.entityId ?: return@forEach
                    when (event.type) {
                        "ATTACK" -> {
                            val target = event.target?.entityId?.takeIf { it > 0 }
                            pendingAttackId = if (target == null) id else null
                            proposedAttackerId = null
                            if (target != null) {
                                effects += Effect(KindEnum.ATTACK, id, target, delay = attackDelay)
                                attackDelay += 420.0
                            }
                        }

                        "PLAY" -> {
                            playTargets[id] = event.target?.entityId
                            if ((next.entities[id] ?: before.entities[id])?.cardType == CardTypeEnum.HERO_POWER)
                                effects += Effect(KindEnum.POWER, id, event.target?.entityId)
                        }
                    }
                }

                is ProtocolEvent.TagChanged -> when (event.tag) {
                    "PROPOSED_ATTACKER" -> proposedAttackerId =
                        event.value.toIntOrNull()?.takeIf { it == pendingAttackId }

                    "PROPOSED_DEFENDER" -> {
                        val attacker = pendingAttackId
                        val target = event.value.toIntOrNull()?.takeIf { it > 0 }
                        if (attacker != null && proposedAttackerId == attacker && target != null) {
                            effects += Effect(KindEnum.ATTACK, attacker, target, delay = attackDelay)
                            attackDelay += 420.0
                            pendingAttackId = null
                            proposedAttackerId = null
                        }
                    }
                }

                is ProtocolEvent.BlockEnded -> {
                    pendingAttackId = null; proposedAttackerId = null
                }

                else -> Unit
            }
        }
        var drawDelay = 0.0
        for (id in before.entities.keys + next.entities.keys) {
            val old = before.entities[id]
            val entity = next.entities[id]
            val oldZone = old?.zone
            val zone = entity?.zone
            when {
                oldZone == ZoneEnum.DECK && zone == ZoneEnum.HAND -> {
                    effects += Effect(KindEnum.DRAW, id, delay = drawDelay, duration = 460.0)
                    drawDelay += 70.0
                }

                oldZone == ZoneEnum.HAND && zone in setOf(ZoneEnum.PLAY, ZoneEnum.SECRET, ZoneEnum.GRAVEYARD) &&
                        (zone != ZoneEnum.GRAVEYARD || playTargets.containsKey(id)) -> {
                    effects += Effect(KindEnum.PLAY, id, playTargets.remove(id), duration = 520.0)
                }

                oldZone == ZoneEnum.PLAY && zone !in setOf(ZoneEnum.PLAY, ZoneEnum.HAND) ->
                    effects += Effect(KindEnum.VANISH, id, delay = attackDelay, duration = 320.0)

                oldZone == ZoneEnum.HAND && zone !in setOf(ZoneEnum.HAND, ZoneEnum.PLAY, ZoneEnum.SECRET) ->
                    effects += Effect(KindEnum.VANISH, id, duration = 260.0)

                zone in setOf(ZoneEnum.PLAY, ZoneEnum.HAND) && oldZone != zone ->
                    effects += Effect(KindEnum.APPEAR, id, duration = 300.0)
            }
            if (old != null && entity != null && oldZone == ZoneEnum.PLAY) {
                val damage = entity.damage - old.damage
                val armor = (old.armor - entity.armor).coerceAtLeast(0)
                if (damage + armor > 0)
                    effects += Effect(
                        KindEnum.DAMAGE, id, amount = damage + armor,
                        delay = if (attackDelay > 0) attackDelay - 200 else 0.0, duration = 560.0
                    )
                else if (damage < 0 && zone == ZoneEnum.PLAY)
                    effects += Effect(KindEnum.HEAL, id, amount = -damage, duration = 560.0)
            }
        }
        if (effects.isEmpty() && next.entities.any { (id, entity) ->
                val old = before.entities[id]
                old != null && entity.zone in setOf(ZoneEnum.PLAY, ZoneEnum.HAND) &&
                        (old.zonePosition != entity.zonePosition || old.controllerId != entity.controllerId)
            }) effects += Effect(KindEnum.SHIFT, 0, duration = 220.0)
        if (effects.isEmpty() && scene == null && queue.isEmpty()) {
            snapshot = next
            return true
        }
        val duration = effects.maxOfOrNull { it.delay + it.duration } ?: 0.0
        val boundedEffects = if (!catchUp && duration > maxPendingMillis) {
            val ratio = maxPendingMillis / duration
            effects.map {
                val delay = it.delay * ratio
                it.copy(delay = delay, duration = minOf(it.duration * ratio, maxPendingMillis - delay))
            }
        } else effects
        val origin = if (effects.isEmpty() && queue.peekLast()?.effects?.isEmpty() == true)
            queue.removeLast().before else before
        queue.addLast(Scene(origin, next, boundedEffects))
        startNext()
        if (catchUp && (pendingScenes > maxPendingScenes || pendingMillis > maxPendingMillis)) {
            queue.clear()
            scene = null
            snapshot = next
        }
        return true
    }

    private fun startNext() {
        while (scene == null && queue.isNotEmpty()) {
            val next = queue.removeFirst()
            snapshot = next.after
            if (next.effects.isNotEmpty()) scene = next
        }
    }

    fun advance(elapsedMillis: Double): Boolean {
        if (!elapsedMillis.isFinite() || elapsedMillis <= 0 || scene == null) return false
        var remaining = elapsedMillis
        while (scene != null) {
            val current = scene!!
            val consumed = minOf(remaining, current.duration - current.elapsed)
            current.elapsed += consumed
            remaining -= consumed
            if (current.elapsed < current.duration) break
            scene = null
            startNext()
            if (remaining <= 0) break
        }
        return true
    }
}
