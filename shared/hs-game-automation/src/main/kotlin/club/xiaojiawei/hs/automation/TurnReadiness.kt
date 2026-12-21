package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.ChoiceSnapshot
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.LegalActions
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.runtime.ActionSlots
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionKey
import club.xiaojiawei.hs.sdk.InteractionOptions
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 在本方回合首次决策和时空扭曲酒馆每次报价前确认可操作画面
 * @author 肖嘉威
 * @date 2026/12/19 16:54
 */
class TurnReadiness(private val defaults: () -> InteractionOptions) {
    private data class Turn(val session: String, val epoch: Long, val number: Int, val player: Int)

    private class Check(val options: InteractionOptions, val offer: ChoiceSnapshot?) {
        val started = System.nanoTime()
        var admitted = false
        var reportedFailure = false
    }

    class Request internal constructor(
        val snapshot: GameSnapshot,
        val player: Int,
        val started: Long,
        private val offer: ChoiceSnapshot?,
    ) {
        fun match(
            source: (InteractionKey) -> Boolean,
            opponentTurn: () -> Boolean,
            locator: () -> GameLayoutLocator?,
            itemReady: (GameLayoutLocator.Located, TargetBorderShapeEnum) -> Boolean,
        ): String? {
            if (offer != null) {
                val projection = ActionLayoutProjection(locator() ?: return null, player, null)
                val shelf = ActionSlots.timewarpShelf(snapshot, offer)
                for (id in offer.offeredEntityIds) {
                    val entity = snapshot.entities[id] ?: continue
                    val slot = ActionSlots.ChoiceSlot(shelf.indexOf(id), shelf.size, id, offer.id)
                    val item = projection.choice(snapshot, slot) ?: continue
                    val shape = if (entity.isTaunt) TargetBorderShapeEnum.TAUNT_MINION else TargetBorderShapeEnum.MINION
                    if (itemReady(item, shape)) return "时空扭曲商品 entityId=$id"
                }
                return null
            }
            val actions = LegalActions.available(snapshot, player)
            if (actions.singleOrNull() is GameAction.EndTurn) return "结束回合".takeUnless { opponentTurn() }
            val sources = actions.asSequence()
                .filterNot {
                    it is GameAction.Freeze || it is GameAction.UpgradeTavern || it is GameAction.ActivateTavernButton
                }
                .mapNotNull(ActionSources::key).distinct()
            for (key in sources) {
                try {
                    if (source(key)) {
                        val entity = snapshot.entities.getValue(key.entityId)
                        return "${ActionSources.border(snapshot, player, entity, key.kind)} entityId=${key.entityId}"
                    }
                } catch (failure: Exception) {
                    if (failure is CancellationException || failure is InterruptedException) throw failure
                    // 单个来源缺少规则时仍检查其余合法动作。
                    continue
                }
            }
            return null
        }
    }

    private val log = LoggerFactory.getLogger(TurnReadiness::class.java)
    private val marker = MarkerFactory.getMarker("ACTION")
    private var turn: Turn? = null
    private var ordinary: Check? = null
    private var shop: Check? = null
    private var pending: Check? = null
    private var request: Request? = null

    @Volatile
    var detail: String? = null
        private set

    @Synchronized
    fun reset() {
        turn = null
        ordinary = null
        shop = null
        clearPending()
    }

    private fun clearPending() {
        pending = null
        request = null
        detail = null
    }

    @Synchronized
    fun observe(snapshot: GameSnapshot, player: Int?, enabled: Boolean): Boolean {
        clearPending()
        if (!enabled || player == null) return false
        val offer = if (snapshot.gameType == "GT_BATTLEGROUNDS") {
            snapshot.choices.values.singleOrNull {
                it.playerId == player && it.status == ChoiceStatusEnum.OFFERED && it.chosenEntityIds.isEmpty()
            }?.takeIf { ChoiceView.choice(snapshot, player, it.id).isTimewarpedTavern }
        } else null
        if (offer == null) {
            if (snapshot.step != "MAIN_ACTION" || snapshot.currentPlayerId != player ||
                LegalActions.hasBlockingChoice(snapshot, player)
            ) return true
            if (!LegalActions.hasCurrentOptions(snapshot)) return false
        }
        val current = Turn(snapshot.version.sessionId, snapshot.version.epoch, snapshot.turn, player)
        if (turn != current) {
            reset()
            turn = current
        }
        // 货架报价和普通招募分别确认，选择完成不能放行普通动作。
        val check = if (offer == null) {
            ordinary ?: Check(defaults(), null).also { ordinary = it }
        } else {
            shop?.takeIf { it.offer?.id == offer.id && it.offer.offeredEntityIds == offer.offeredEntityIds }
                ?: Check(defaults(), offer).also { shop = it }
        }
        if (check.admitted) return true
        pending = check
        request = Request(snapshot, player, check.started, offer)
        return evaluate(check, null)
    }

    /**
     * 在宿主的视觉线程采样，不占用日志发布锁。仅接受仍属于当前请求和快照的结果。
     */
    fun poll(sample: (Request) -> String?): Boolean {
        val (check, target) = synchronized(this) {
            (pending ?: return false) to (request ?: return false)
        }
        val reason = try {
            sample(target)
        } catch (_: CancellationException) {
            return false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        } catch (failure: Exception) {
            if (!check.reportedFailure) {
                check.reportedFailure = true
                log.warn(marker, "回合就绪采样失败，等待可用画面", failure)
            }
            null
        }
        return synchronized(this) {
            if (pending !== check || request?.snapshot?.version != target.snapshot.version) false
            else evaluate(check, reason)
        }
    }

    private fun evaluate(check: Check, sample: String?): Boolean {
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - check.started)
        val policy = check.options.sourceReadiness
        val expired = elapsed >= (check.options.readinessTimeout?.toMillis() ?: Long.MAX_VALUE)
        val timedOut = expired && policy == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE
        val waitExpired = expired && policy == InputReadinessPolicyEnum.WAIT_UNTIL_READY
        when {
            policy == null || policy == InputReadinessPolicyEnum.IGNORE -> Unit
            timedOut -> log.warn(
                marker, "策略调度超时放行：turn={}，choiceId={}，等待={}ms", turn?.number, check.offer?.id, elapsed
            )

            waitExpired || sample == null -> {
                val label = if (check.offer == null) "本方回合动作" else "时空扭曲商品"
                if (waitExpired) {
                    request = null
                    detail = "等待${label}可用超时"
                } else detail = "等待${label}可用"
                return false
            }

            else -> log.debug(
                marker, "策略调度放行：turn={}，choiceId={}，依据={}，等待={}ms",
                turn?.number, check.offer?.id, sample, elapsed
            )
        }
        check.admitted = true
        clearPending()
        return true
    }

    @get:Synchronized
    val waiting: Boolean get() = request != null
}
