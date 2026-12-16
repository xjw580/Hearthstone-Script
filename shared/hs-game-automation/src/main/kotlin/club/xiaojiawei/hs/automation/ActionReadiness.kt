package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionState
import club.xiaojiawei.hs.sdk.ReadinessEnum
import org.slf4j.LoggerFactory
import org.slf4j.MarkerFactory

/**
 * 决定动作来源和结束回合按钮何时允许发送输入。
 * @author 肖嘉威
 * @date 2026/11/29 20:01
 */
object ActionReadiness {
    val noSourceFrame = InteractionState(ReadinessEnum.UNKNOWN, reason = "尚未取得来源位置的当前画面")

    fun validateHandSource(dispatch: DispatchContext, before: GameSnapshot, sourceId: Int) {
        val current = dispatch.latestObservation().snapshot.entities[sourceId]
        val expected = before.entities.getValue(sourceId)
        if (current == null || current.zone != ZoneEnum.HAND || current.controllerId != expected.controllerId ||
            current.cardId != expected.cardId || current.cardType != expected.cardType
        ) throw ActionInputRejected("手牌来源身份已改变，未发送出牌输入")
    }

    /**
     * 采色规则允许跳过时 sample 返回 null；没有有效画面时返回 noSourceFrame。
     */
    fun awaitSource(
        context: DispatchContext,
        policy: InputReadinessPolicyEnum,
        expired: () -> Boolean,
        sample: () -> InteractionState?,
        warn: (String) -> Unit,
    ) {
        if (policy == InputReadinessPolicyEnum.IGNORE) return
        while (true) {
            context.decisionContext().cancellation.throwIfCancelled()
            context.validateBeforeSend().ifPresent { throw ActionInputRejected(it) }
            val state = sample() ?: return
            if (state.readiness == ReadinessEnum.READY) return
            if (policy == InputReadinessPolicyEnum.REQUIRE_READY)
                throw ActionInputRejected(state.reason.ifBlank { "来源尚未取得可操作视觉证据" } + "；未发送输入")
            if (expired()) {
                if (policy == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE) {
                    warn("等待来源可操作超时，按等待并操作继续：actionId=${context.actionId()}，action=${context.action()}，原因=${state.reason}")
                    return
                }
                throw ActionInputRejected("等待来源可操作超时，未发送输入")
            }
            Thread.sleep(33)
        }
    }

    /**
     * sample 返回对手回合模板的匹配结果。null 表示没有可用于本次检查的新画面。
     */
    fun awaitEndTurn(
        policy: InputReadinessPolicyEnum,
        expired: () -> Boolean,
        checkAllowed: () -> Unit,
        sample: () -> Boolean?,
        captureExpired: () -> Boolean = { false },
    ) {
        if (policy == InputReadinessPolicyEnum.IGNORE) return
        while (true) {
            checkAllowed()
            when (sample()) {
                null -> {
                    if (expired()) throw ActionInputRejected("等待游戏响应或结束回合按钮画面超时，未发送输入")
                    if (captureExpired()) throw ActionInputRejected("未取得结束回合按钮的画面")
                }
                false -> return
                true -> {
                    if (policy == InputReadinessPolicyEnum.REQUIRE_READY)
                        throw ActionInputRejected("按钮仍显示对手回合，未发送输入")
                    if (expired()) {
                        if (policy == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE) {
                            LoggerFactory.getLogger(ActionReadiness::class.java).warn(
                                MarkerFactory.getMarker("ACTION"), "等待结束回合按钮可用超时，按配置继续执行"
                            )
                            return
                        }
                        throw ActionInputRejected("等待结束回合按钮可用超时，未发送输入")
                    }
                }
            }
            Thread.sleep(33)
        }
    }
}
