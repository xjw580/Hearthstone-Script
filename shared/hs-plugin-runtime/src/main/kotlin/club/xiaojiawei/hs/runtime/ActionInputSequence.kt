package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.ChoiceSnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory

/**
 * 按动作顺序编排行为步骤及连续目标的交接。
 * @author 肖嘉威
 * @date 2026/11/26 15:09
 */
class ActionInputSequence(private val dispatch: DispatchContext) {
    private val action = dispatch.action()
    private val targets = targets(action)

    val targetCount get() = targets.size
    val multipleTargets get() = targetCount > 1

    @Volatile
    var submittedTargetCount = 0
        private set

    val confirmationTargetCount: Int? get() = submittedTargetCount.takeIf { multipleTargets }

    fun sentResult() = ActionResult(
        dispatch.actionId(), ActionResult.StatusEnum.SENT, "输入已发送，等待所要求的确认",
        submittedTargetCount = submittedTargetCount,
    )

    data class Step(val index: Int, val targetIndex: Int, val targetId: Int?)

    fun reportSubmitted() {
        log.debug(actionLog, "提交策略动作：actionId={}，action={}", dispatch.actionId(), action)
    }

    fun runSteps(
        stepCount: () -> Int,
        awaitTargetRelease: (Step) -> Unit,
        afterStep: (Step) -> Unit = {},
        send: (Step) -> Int,
    ) {
        var index = 0
        while (true) {
            val count = stepCount()
            if (index >= count) return
            check(count >= targetCount) { "动作输入步骤缺少目标" }
            val targetIndex = index - (count - targetCount)
            val step = Step(index, targetIndex, targets.getOrNull(targetIndex))
            val consumed = send(step)
            check(consumed in 0..(stepCount() - index)) { "动作输入步骤增量无效" }
            if (consumed == 0) continue
            if (step.targetId != null) {
                submittedTargetCount++
                if (targetIndex < targets.lastIndex) awaitTargetRelease(step)
            }
            afterStep(step)
            index += consumed
        }
    }

    fun requireAllowed(initial: Boolean, observed: Observation? = null) {
        dispatch.decisionContext().cancellation.throwIfCancelled()
        val rejected = if (initial) dispatch.validateBeforeSend(observed) else dispatch.validateInteractionContinuation()
        rejected.ifPresent { throw ActionInputRejected(it) }
    }

    fun checkTarget(before: GameSnapshot, current: GameSnapshot, sourceId: Int, targetId: Int) {
        targetRejection(action, before, current, sourceId, targetId)?.let { throw ActionInputRejected(it) }
        val target = current.entities.getValue(targetId)
        if (target.zone == ZoneEnum.PLAY) return
        val player = dispatch.decisionContext().playerId
        if (target.zone == ZoneEnum.HAND && target.controllerId == player) {
            if (current.gameType == "GT_BATTLEGROUNDS") return
            if (action is GameAction.UsePower && action.targetEntityId == targetId &&
                before.entities[sourceId]?.cardType == CardTypeEnum.LOCATION
            ) return
            // 出牌首个目标已由输入前的选项授权。连续指向只接受当前来源仍在请求的手牌。
            if (action is GameAction.PlayCard && action.entityId == sourceId && targetId != sourceId &&
                targets.getOrNull(submittedTargetCount) == targetId &&
                (submittedTargetCount == 0 || targetChoice(current, player, sourceId, action.choiceEntityId, targetId) != null)
            ) return
        }
        throw ActionInputRejected("目标实体已离开本次指向的位置")
    }

    companion object {
        private val log = LoggerFactory.getLogger(ActionInputSequence::class.java)
        private val actionLog = MarkerFactory.getMarker("ACTION")

        fun targetCount(action: GameAction): Int = targets(action).size

        fun targetChoice(
            current: GameSnapshot, player: Int, source: Int, branch: Int?, target: Int,
        ): ChoiceSnapshot? = ChoiceRequestState.offered(current, player).singleOrNull {
            (it.sourceEntityId == source || branch != null && it.sourceEntityId == branch) &&
                    target in it.offeredEntityIds
        }

        fun targetRejection(
            action: GameAction, before: GameSnapshot, current: GameSnapshot, sourceId: Int, targetId: Int,
        ): String? {
            val source = current.entities[sourceId] ?: return "来源实体已消失"
            val target = current.entities[targetId] ?: return "目标实体已消失"
            val originalSource = before.entities[sourceId] ?: return "来源实体已改变"
            val originalTarget = before.entities[targetId] ?: return "目标实体已改变"
            if (source.cardId != originalSource.cardId || source.controllerId != originalSource.controllerId ||
                target.cardId != originalTarget.cardId || target.controllerId != originalTarget.controllerId
            ) return "来源或目标的身份、控制者已改变"
            if (target.zone != originalTarget.zone) return "目标实体已离开本次指向的位置"
            val resolvingSpell = action is GameAction.PlayCard && action.targetEntityIds.size > 1 &&
                    originalSource.cardType in setOf(CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL) &&
                    source.zone == ZoneEnum.GRAVEYARD
            val sourcePresent = if (action is GameAction.PlayCard) {
                source.zone == ZoneEnum.HAND || source.zone == ZoneEnum.PLAY || resolvingSpell
            } else source.zone == originalSource.zone
            return if (sourcePresent) null else "来源实体已离场"
        }

        private fun targets(action: GameAction): List<Int> = when (action) {
            is GameAction.Attack -> listOf(action.targetId)
            is GameAction.PlayCard -> action.targetEntityIds
            is GameAction.UsePower -> listOfNotNull(action.targetEntityId)
            else -> emptyList()
        }

        /**
         * 连续指向的现有结果证据只能证明首个日志目标。
         */
        fun confirmationResult(action: GameAction, result: ActionResult): ActionResult =
            if (action is GameAction.PlayCard && action.targetEntityIds.size > 1 && result.status == ActionResult.StatusEnum.CONFIRMED)
                result.copy(
                    status = ActionResult.StatusEnum.UNKNOWN,
                    detail = "全部目标点击已发送，现有确认证据无法确认整条连续指向已完成",
                )
            else result
    }
}

class ActionInputRejected(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
