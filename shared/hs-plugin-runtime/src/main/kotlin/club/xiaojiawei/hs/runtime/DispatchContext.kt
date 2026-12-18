/**
 * @author 肖嘉威
 * @date 2026/10/24
 */
package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import club.xiaojiawei.hs.sdk.GameObservation
import club.xiaojiawei.hs.sdk.InteractionOptions
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.BooleanSupplier
import java.util.function.Supplier

/**
 * 动作发送许可。排队或等待界面后，实际发送输入前必须调用 [validateBeforeSend]。
 * 此校验仅保护本地执行边界，无法将远端游戏状态变化与输入交付组成原子操作。
 */
class DispatchContext internal constructor(
    actionId: String?, action: GameAction?, decisionContext: DecisionContext?,
    observation: Supplier<Observation?>?, active: BooleanSupplier?, clock: Clock?,
    val confirmationTimeout: Duration? = null,
    val confirmation: ConfirmationOptions? = null,
    val interaction: InteractionOptions? = null,
    private val executionDeadline: Instant = requireNotNull(decisionContext).deadline,
    private val strictMode: Boolean = false,
    private val surrender: SurrenderPolicy? = null,
) {
    private val actionId: String
    private val action: GameAction
    private val decisionContext: DecisionContext
    private val observation: Supplier<Observation?>
    private val active: BooleanSupplier
    private val clock: Clock
    val sourceObservation: GameObservation get() = decisionContext.observation
    val hostSurrender: Boolean get() = surrender != null

    /**
     * 仅在菜单确认且即将点击认输时占用本局的提交机会。
     */
    fun claimSurrender() {
        val policy = surrender ?: return
        val latest = latestObservation()
        validateBeforeSend(latest).ifPresent { throw ActionInputRejected(it) }
        val player = decisionContext.playerId
        val kind = DecisionRequest.infer(latest, player)?.kind
        if (policy.evaluate(latest.snapshot, player, kind) == null ||
            !policy.claim(sourceObservation.snapshot.version)
        ) throw ActionInputRejected("自动投降条件已变化或本局已提交")
    }

    init {
        this.actionId = Objects.requireNonNull<String>(actionId)
        this.action = Objects.requireNonNull<GameAction>(action)
        this.decisionContext = Objects.requireNonNull<DecisionContext>(decisionContext)
        this.observation = Objects.requireNonNull<Supplier<Observation?>>(observation)
        this.active = Objects.requireNonNull<BooleanSupplier>(active)
        this.clock = Objects.requireNonNull<Clock>(clock)
    }

    fun actionId(): String {
        return actionId
    }

    fun action(): GameAction {
        return action
    }

    /** 单动作确认等待时间；为空时由宿主读取策略设置，不影响决策截止时间。 */
    fun confirmationTimeout(): Duration? = confirmationTimeout

    fun decisionContext(): DecisionContext {
        return decisionContext
    }

    fun latestObservation(): Observation {
        return Objects.requireNonNull<Observation>(observation.get(), "游戏观测不可用")
    }

    /**
     * 校验发送许可和动作合法性；指定观测时可用同一快照计算输入位置。
     */
    @JvmOverloads
    fun validateBeforeSend(current: Observation? = null): Optional<String> {
        val lease = validateLease()
        if (lease.isPresent()) return lease
        val latest = current ?: latestObservation()
        if (surrender == null) return ActionValidator.reject(decisionContext, action, latest, strictMode)
        check(action is GameAction.Concede)
        val source = sourceObservation.snapshot.version
        val state = latest.snapshot
        return when {
            !latest.scopeActive || !latest.decisionReady || state.syncStatus != SyncStatusEnum.SYNCHRONIZED ->
                Optional.of("投降输入未就绪")

            source.sessionId != state.version.sessionId || source.epoch != state.version.epoch ->
                Optional.of("投降所属对局已变化")

            !surrender.supports(state) || state.player(decisionContext.playerId).entity == null ->
                Optional.of("投降所属模式或玩家已变化")

            else -> Optional.empty()
        }
    }

    /**
     * 已开始选择来源后检查交互边界；允许本次选择引起的普通日志推进。
     */
    fun validateInteractionContinuation(): Optional<String> {
        val lease = validateLease()
        if (lease.isPresent) return lease
        val current = latestObservation()
        if (!current.scopeActive) return Optional.of("动作所属策略会话已结束")
        val state = current.snapshot
        val reason = DecisionBoundary.reason(sourceObservation.snapshot, state, decisionContext.playerId)
        if (reason != null) return Optional.of(reason)
        if ((action is GameAction.Choose || action is GameAction.SelectHero || action is GameAction.Mulligan) &&
            ChoiceRequestState.offered(sourceObservation.snapshot, decisionContext.playerId) !=
            ChoiceRequestState.offered(state, decisionContext.playerId)
        ) {
            if (strictMode) return Optional.of("选择请求已变化")
            return ActionValidator.reject(decisionContext, action, current)
        }
        return Optional.empty()
    }

    private fun validateLease(): Optional<String> {
        if (decisionContext.cancellation
                .isCancelled() || !active.getAsBoolean()
        ) return Optional.of<String>("动作已取消或执行调用已结束")
        if (!clock.instant().isBefore(executionDeadline)) return Optional.of<String>("动作执行已超过截止时间")
        return Optional.empty<String>()
    }
}
