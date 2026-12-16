package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.ChoiceKindEnum
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.Located
import club.xiaojiawei.hs.core.ObservedGameTracker.GameKey
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.ActionSlots
import java.time.Duration

/**
 * 提交起手换牌选择。
 * @author 肖嘉威
 * @date 2026/11/28 23:15
 */
class MulliganInput(
    private val nanoTime: () -> Long = System::nanoTime,
    private val waitForFrame: () -> Unit = { Thread.sleep(33) },
) {
    private data class Request(val game: GameKey, val player: Int, val choice: Int)
    private class Progress(val request: Request, val remaining: ArrayDeque<Int>) {
        var lastConfirm: Long? = null
    }

    private var progress: Progress? = null
    @Volatile
    private var completed: Request? = null

    fun isConfirmed(snapshot: GameSnapshot, player: Int?): Boolean {
        val request = completed ?: return false
        if (request.player != player || request.game != GameKey.of(snapshot.version)) return false
        val choice = snapshot.choice(request.player, request.choice) ?: return false
        return choice.kind == ChoiceKindEnum.MULLIGAN && choice.status == ChoiceStatusEnum.OFFERED
    }

    fun <Frame : Any> submit(
        snapshot: GameSnapshot,
        player: Int,
        slots: List<ActionControls.MulliganSlot>,
        currentSnapshot: () -> GameSnapshot,
        checkHost: () -> Unit,
        checkAllowed: (initial: Boolean) -> Unit,
        nextFrame: (Frame?) -> Frame?,
        screenVisible: (Frame) -> Boolean,
        beforeConfirm: () -> Unit,
        send: (entityId: Int?, Frame, beforeClick: () -> Boolean) -> Boolean,
    ) {
        val offer = snapshot.choices.values.single {
            it.playerId == player && it.kind == ChoiceKindEnum.MULLIGAN && it.status == ChoiceStatusEnum.OFFERED
        }
        val request = Request(GameKey.of(snapshot.version), player, offer.id)
        if (completed == request) return
        val state = progress?.takeIf { it.request == request } ?: Progress(
            request, ArrayDeque(slots.filter { it.replace }.map { it.entityId }),
        ).also { progress = it }
        var firstInput = true
        var tracking = false
        var previous: Frame? = null

        fun pending(): Boolean {
            checkHost()
            val current = currentSnapshot()
            if (GameKey.of(current.version) != request.game || current.syncStatus != SyncStatusEnum.SYNCHRONIZED)
                throw ActionInputRejected("换牌请求所属对局已变化")
            val choice = current.choice(player, request.choice)
            if (choice?.status == ChoiceStatusEnum.COMPLETED || current.player(player).mulliganState == "DONE") {
                if (state.lastConfirm == null) throw ActionInputRejected("本方换牌已结束")
                completed = request
                return false
            }
            if (choice?.status != ChoiceStatusEnum.OFFERED || choice.offeredEntityIds != offer.offeredEntityIds ||
                current.step != snapshot.step) throw ActionInputRejected("换牌请求已失效")
            checkAllowed(firstInput)
            return true
        }

        while (pending()) {
            val frame = nextFrame(previous)
            if (frame != null) {
                previous = frame
                val visible = screenVisible(frame)
                val lastConfirm = state.lastConfirm
                if (!visible && lastConfirm != null) {
                    completed = request
                    return
                }
                if (visible && (lastConfirm == null || nanoTime() - lastConfirm >= retryInterval.toNanos())) {
                    val entity = state.remaining.firstOrNull()
                    val sent = send(entity, frame) beforeClick@{
                        if (!pending()) return@beforeClick false
                        if (entity == null && !tracking) {
                            beforeConfirm()
                            tracking = true
                        }
                        true
                    }
                    if (completed == request) return
                    if (sent) {
                        firstInput = false
                        if (entity == null) state.lastConfirm = nanoTime() else state.remaining.removeFirst()
                    }
                }
            }
            waitForFrame()
        }
    }

    companion object {
        private val retryInterval = Duration.ofSeconds(1)

        internal fun project(
            locator: GameLayoutLocator, snapshot: GameSnapshot, slots: List<ActionControls.MulliganSlot>, entityId: Int?,
        ): Located? {
            if (entityId == null) return locator.mulliganConfirm()
            val index = slots.indexOfFirst { it.entityId == entityId }
            if (index < 0) return null
            val model = ActionSlots.choiceModel(snapshot.entities.getValue(entityId), snapshot)
            return locator.mulliganCard(index, slots.size, model)
        }

        fun projectedControls(
            locator: GameLayoutLocator?, snapshot: GameSnapshot, slots: List<ActionControls.MulliganSlot>,
        ): Map<Int?, Located> {
            if (locator == null || snapshot.gameType == "GT_BATTLEGROUNDS")
                throw ActionInputRejected("无法定位起手换牌面板")
            return (slots.map { it.entityId } + null).associateWith { id ->
                val located = project(locator, snapshot, slots, id)
                if (located?.clickPoint == null || located.hitBounds == null)
                    throw ActionInputRejected(if (id == null) "无法定位换牌确认按钮" else "无法定位起手卡牌：$id")
                located
            }
        }
    }
}
