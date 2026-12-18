package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.ChoiceKindEnum
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.ChoiceVisibilityEnum
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.CardModel
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionOptions
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory
import java.time.Duration
import java.util.concurrent.CancellationException

/**
 * 在换牌、发现、饰品和英雄选择前按配置等待客户端界面可操作。
 * @author 肖嘉威
 * @date 2026/11/26 16:35
 */
class ChoiceReadinessGate(
    private val options: (ConfirmationOperationEnum) -> InteractionOptions,
    private val prepareVisual: (Target, () -> Unit) -> VisualConfirmation,
    private val report: (Target, Int, String) -> Unit = ::logReadiness,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    data class Target(
        val operation: ConfirmationOperationEnum,
        val candidateCount: Int?,
        val sourceCardId: String? = null,
        val firstModel: CardModel? = null,
    )

    private data class Key(
        val session: String,
        val epoch: Long,
        val player: Int,
        val choice: Int,
        val candidates: List<Int>,
        val target: Target,
    )

    private class Check(val key: Key, val options: InteractionOptions) {
        val label = key.target.operation.label.removeSuffix("就绪")
        var visual: VisualConfirmation? = null
        var deadlineNanos: Long? = null
        var ready = false
        var rejected = false
        var detail = "等待${label}界面就绪"
    }

    private val lock = Any()
    private var pending: Check? = null

    val detail: String? get() = synchronized(lock) { pending?.takeUnless { it.ready }?.detail }

    /**
     * 更新日志观测并返回当前选择是否可提供给策略。
     */
    fun observe(snapshot: GameSnapshot, playerId: Int?, baseReady: Boolean, running: Boolean): Boolean =
        synchronized(lock) {
            if (!baseReady || playerId == null || snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED) {
                clear()
                return@synchronized true
            }
            val choice = snapshot.choices.values.singleOrNull {
                it.playerId == playerId && it.status == ChoiceStatusEnum.OFFERED
            }
            if (choice == null || choice.chosenEntityIds.isNotEmpty()) {
                clear()
                return@synchronized true
            }
            val target = when {
                snapshot.gameType == "GT_BATTLEGROUNDS" && choice == snapshot.battlegrounds(playerId).heroChoice &&
                        choice.metadata.visibility in setOf(ChoiceVisibilityEnum.UNKNOWN, ChoiceVisibilityEnum.SHOWN) ->
                    Target(ConfirmationOperationEnum.SELECT_HERO, null)

                choice.kind == ChoiceKindEnum.MULLIGAN && snapshot.gameType != "GT_BATTLEGROUNDS" &&
                        snapshot.step.contains("MULLIGAN") ->
                    Target(ConfirmationOperationEnum.MULLIGAN_READY, null)

                choice.kind == ChoiceKindEnum.GENERAL && choice.offeredEntityIds.size >= 2 &&
                        choice.metadata.visibility == ChoiceVisibilityEnum.SHOWN -> {
                    val view = ChoiceView.choice(snapshot, playerId, choice.id)
                    if (!view.complete) {
                        clear()
                        return@synchronized false
                    }
                    if (view.isTimewarpedTavern || view.isTimelineChoice) null else {
                        val model = ActionSlots.choiceModelOrNull(view.candidates.first(), snapshot, view)
                        if (model == null) {
                            clear()
                            return@synchronized false
                        }
                        Target(
                            if (DiscoverChoiceLayout.trinketLayout(view)) ConfirmationOperationEnum.TRINKET_READY
                            else ConfirmationOperationEnum.DISCOVER_READY,
                            choice.offeredEntityIds.size, view.source?.cardId, model,
                        )
                    }
                }

                else -> null
            }
            if (target == null) {
                clear()
                return@synchronized true
            }
            if (!running) {
                clear()
                return@synchronized false
            }
            val key = Key(
                snapshot.version.sessionId,
                snapshot.version.epoch,
                playerId,
                choice.id,
                choice.offeredEntityIds.toList(),
                target,
            )
            if (pending?.key != key) {
                clear()
                pending = try {
                    val config = options(target.operation)
                    Check(key, config).apply {
                        ready = options.sourceReadiness == null || options.sourceReadiness == InputReadinessPolicyEnum.IGNORE
                        if (!ready && target.operation == ConfirmationOperationEnum.MULLIGAN_READY) {
                            deadlineNanos = nanoTime() + requireNotNull(config.readinessTimeout).toNanos()
                        }
                        val result = if (ready) "跳过检查，允许策略选择" else "等待画面匹配"
                        report(target, choice.id, "候选数=${key.candidates.size}，策略=${options.sourceReadiness}，$result")
                    }
                } catch (failure: Exception) {
                    if (failure is CancellationException || failure is InterruptedException) throw failure
                    if (target.operation == ConfirmationOperationEnum.MULLIGAN_READY) throw failure
                    Check(key, InteractionOptions()).apply {
                        ready = true
                        logSkipped(this, failure)
                    }
                }
            }
            pending?.ready == true
        }

    /**
     * 从单一检查线程推进视觉状态。仅当本次检查放行策略时返回 true。
     */
    fun poll(): Boolean {
        val check = synchronized(lock) { pending?.takeUnless { it.ready } } ?: return false
        try {
            val visual = synchronized(lock) { check.visual } ?: prepareVisual(check.key.target) {
                synchronized(lock) {
                    if (pending !== check) throw CancellationException("${check.label}已失效")
                }
            }.also { created ->
                synchronized(lock) {
                    if (pending !== check) {
                        created.close()
                        throw CancellationException("${check.label}已失效")
                    }
                    check.visual = created
                    if (check.deadlineNanos == null) {
                        check.deadlineNanos = nanoTime() +
                                (check.options.readinessTimeout ?: Duration.ofMillis(1500)).toNanos()
                    }
                }
            }
            return evaluate(check, visual.current())
        } catch (_: CancellationException) {
            return false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        } catch (failure: Exception) {
            return synchronized(lock) {
                if (pending !== check) return@synchronized false
                closeVisual(check)
                if (check.key.target.operation != ConfirmationOperationEnum.MULLIGAN_READY) {
                    check.ready = true
                    logSkipped(check, failure)
                    return@synchronized true
                }
                val detail = "换牌界面检查失败：${failure.message ?: failure.javaClass.simpleName}"
                if (check.detail != detail) {
                    check.detail = detail
                    logger.warn(actionMarker, "选择前视觉确认：choiceId={}，{}", check.key.choice, detail)
                }
                evaluate(check, null)
            }
        }
    }

    private fun evaluate(check: Check, matched: Boolean?): Boolean = synchronized(lock) {
        if (pending !== check) return@synchronized false
        val policy = check.options.sourceReadiness
        val previouslyRejected = check.rejected
        if (matched == true) check.ready = true
        else if (matched == false && policy == InputReadinessPolicyEnum.REQUIRE_READY) {
            check.rejected = true
            check.detail = "${check.label}界面尚未就绪，未调用策略"
        } else if (check.deadlineNanos?.let { nanoTime() >= it } == true) {
            if (policy == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE) check.ready = true
            else {
                check.rejected = true
                check.detail = "等待${check.label}界面就绪超时，未调用策略"
            }
        }
        if (check.ready || check.rejected && !previouslyRejected) {
            val result = when {
                matched == true -> "匹配成功，允许策略选择"
                check.ready -> "等待匹配超时，按配置允许策略选择"
                else -> check.detail
            }
            if (matched == true) report(check.key.target, check.key.choice, "策略=$policy，$result")
            else logger.warn(
                actionMarker, "选择前视觉确认：{}，choiceId={}，策略={}，{}",
                check.key.target.operation.label, check.key.choice, policy, result
            )
        }
        if (check.ready) closeVisual(check)
        check.ready
    }

    fun retryRejected(): Boolean = synchronized(lock) {
        if (pending?.let { it.rejected && !it.ready } != true) return@synchronized false
        clear()
        true
    }

    fun reset() = synchronized(lock) { clear() }

    private fun clear() {
        val previous = pending
        pending = null
        if (previous != null) closeVisual(previous)
    }

    private fun closeVisual(check: Check) {
        val visual = check.visual
        check.visual = null
        try {
            visual?.close()
        } catch (failure: Exception) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            logger.warn(actionMarker, "释放选择就绪检查失败：choiceId={}", check.key.choice, failure)
        }
    }

    private fun logSkipped(check: Check, failure: Exception) {
        val message = "跳过${check.label}就绪检查：${failure.message ?: failure.javaClass.simpleName}"
        logger.warn(actionMarker, "选择前视觉确认：choiceId={}，{}", check.key.choice, message)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(ChoiceReadinessGate::class.java)
        private val actionMarker = MarkerFactory.getMarker("ACTION")

        fun logReadiness(target: Target, choiceId: Int, message: String) {
            logger.debug(actionMarker, "选择前视觉确认：{}，choiceId={}，{}", target.operation.label, choiceId, message)
        }
    }
}
