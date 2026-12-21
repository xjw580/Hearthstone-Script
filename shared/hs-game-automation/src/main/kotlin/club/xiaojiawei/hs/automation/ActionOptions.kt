package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.core.ActionLogTracker
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.ActionInputSequence
import club.xiaojiawei.hs.runtime.ConfirmationOperationEnum
import club.xiaojiawei.hs.runtime.ConfirmationOperationTypeEnum
import club.xiaojiawei.hs.runtime.OperationDefaults
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionOptions
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 解析动作准备与确认使用的宿主默认值和单次请求选项。
 * @author 肖嘉威
 * @date 2026/11/27 12:28
 */
object ActionOptions {
    val defaultLogTimeout: Duration = Duration.ofSeconds(3)

    enum class LogTrackingEnum { NONE, CONFIRMATION, ACCEPTANCE }

    enum class ChoiceReadinessEnum { READY, WAIT, PROCEED, NOT_READY, TIMED_OUT, NO_FRAME }

    fun usesPlaySettlement(operation: ConfirmationOperationEnum): Boolean = when (operation) {
        ConfirmationOperationEnum.PLAY_MINION, ConfirmationOperationEnum.PLAY_SPELL,
        ConfirmationOperationEnum.PLAY_WEAPON, ConfirmationOperationEnum.PLAY_HERO,
        ConfirmationOperationEnum.PLAY_LOCATION -> true

        else -> false
    }

    fun defaults(
        operation: ConfirmationOperationEnum,
        log: Boolean = operation.supportsLog,
        visual: Boolean = operation.isEmote || operation == ConfirmationOperationEnum.ENTER_TOURNAMENT ||
                operation == ConfirmationOperationEnum.START_MATCHING,
        logTimeoutMillis: Long = if (usesPlaySettlement(operation)) 1500L else defaultLogTimeout.toMillis(),
    ): OperationDefaults = if (operation.type == ConfirmationOperationTypeEnum.PLAY_CARD) {
        OperationDefaults(
            log = log,
            visual = visual,
            sourceReadiness = InputReadinessPolicyEnum.WAIT_THEN_EXECUTE,
            readinessTimeoutMillis = 2000,
            targetTimeoutMillis = 4000,
            logTimeoutMillis = logTimeoutMillis,
        )
    } else OperationDefaults(
        log = log,
        visual = visual,
        sourceReadiness = when {
            operation.type == ConfirmationOperationTypeEnum.ATTACK_AND_POWER && operation.supportsReadiness ->
                InputReadinessPolicyEnum.WAIT_THEN_EXECUTE

            operation == ConfirmationOperationEnum.DISCOVER_READY -> InputReadinessPolicyEnum.WAIT_UNTIL_READY
            operation == ConfirmationOperationEnum.CHOOSE_ONE_READY || operation == ConfirmationOperationEnum.SELECT_HERO ||
                    operation == ConfirmationOperationEnum.MULLIGAN_READY || operation == ConfirmationOperationEnum.TURN_START ->
                InputReadinessPolicyEnum.WAIT_THEN_EXECUTE

            else -> InputReadinessPolicyEnum.IGNORE
        },
        readinessTimeoutMillis = when {
            operation.type == ConfirmationOperationTypeEnum.ATTACK_AND_POWER && operation.supportsReadiness -> 2000
            operation == ConfirmationOperationEnum.DISCOVER_READY -> 3000
            operation == ConfirmationOperationEnum.TURN_START -> 5000
            operation == ConfirmationOperationEnum.SELECT_HERO -> 10000
            operation == ConfirmationOperationEnum.MULLIGAN_READY -> 30_000
            else -> 1500
        },
        logTimeoutMillis = logTimeoutMillis,
    )

    fun confirmation(
        operation: ConfirmationOperationEnum,
        explicit: ConfirmationOptions?,
        defaults: () -> ConfirmationOptions,
    ): ConfirmationOptions {
        val supported = operation.supported(explicit ?: ConfirmationOptions())
        if (supported.log != null && supported.visual != null) return supported
        return inheritConfirmation(supported, defaults())
    }

    fun inheritConfirmation(explicit: ConfirmationOptions, defaults: ConfirmationOptions): ConfirmationOptions =
        ConfirmationOptions(
            explicit.log ?: defaults.log ?: throw ActionInputRejected("缺少默认日志确认设置"),
            explicit.visual ?: defaults.visual ?: throw ActionInputRejected("缺少默认视觉确认设置"),
        )

    fun prepareConfirmation(
        options: ConfirmationOptions,
        prepareVisual: () -> Unit,
        warn: (String) -> Unit,
    ): ConfirmationOptions {
        if (options.visual != true) return options
        try {
            prepareVisual()
            return options
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is InterruptedException || failure is ActionInputRejected)
                throw failure
            val detail = "视觉确认配置不可用：${failure.message ?: failure.javaClass.simpleName}"
            if (options.log != true) throw ActionInputRejected(detail, failure)
            warn("$detail，按日志确认")
            return options.copy(visual = false)
        }
    }

    fun executionConfirmation(
        action: GameAction,
        gameType: String,
        operation: ConfirmationOperationEnum,
        explicit: ConfirmationOptions?,
        defaults: () -> ConfirmationOptions,
    ): ConfirmationOptions {
        val options = confirmation(operation, explicit, defaults)
        return if (options.log == true && !ActionLogTracker.supported(action, gameType)) {
            options.copy(log = false)
        } else options
    }

    fun interactionDefaults(defaults: OperationDefaults): InteractionOptions = InteractionOptions(
        sourceReadiness = defaults.sourceReadiness,
        checkTarget = defaults.checkTarget,
        readinessTimeout = Duration.ofMillis(defaults.readinessTimeoutMillis),
        targetTimeout = Duration.ofMillis(defaults.targetTimeoutMillis),
        abilitySelectionDelay = Duration.ZERO,
        checkIdentity = defaults.checkIdentity,
    )

    fun interaction(
        operation: ConfirmationOperationEnum,
        explicit: InteractionOptions?,
        defaults: InteractionOptions,
    ): InteractionOptions = operation.supported(
        InteractionOptions(
            explicit?.sourceReadiness ?: defaults.sourceReadiness,
            explicit?.checkTarget ?: defaults.checkTarget,
            explicit?.readinessTimeout ?: defaults.readinessTimeout,
            explicit?.targetTimeout ?: defaults.targetTimeout,
            explicit?.abilitySelectionDelay ?: defaults.abilitySelectionDelay ?: Duration.ZERO,
            explicit?.checkIdentity ?: defaults.checkIdentity ?: false,
        )
    )

    fun executionInteraction(
        operation: ConfirmationOperationEnum,
        explicit: InteractionOptions?,
        defaults: InteractionOptions,
    ): InteractionOptions {
        val options = interaction(operation, explicit, defaults)
        return if (operation == ConfirmationOperationEnum.SELECT_HERO) {
            options.copy(sourceReadiness = InputReadinessPolicyEnum.IGNORE)
        } else options
    }

    fun inputAllowance(
        action: GameAction,
        options: InteractionOptions,
        choiceOptions: () -> InteractionOptions,
    ): Duration {
        var allowance = Duration.ZERO
        val targets = ActionInputSequence.targetCount(action)
        if (action is GameAction.PlayCard && action.choiceEntityId != null) {
            val choice = choiceOptions()
            if (choice.sourceReadiness != InputReadinessPolicyEnum.IGNORE) {
                allowance += choice.readinessTimeout ?: throw ActionInputRejected("缺少抉择就绪等待上限")
            }
        }
        if (action is GameAction.UsePower && action.abilityEntityId != null && targets > 0) {
            allowance += options.abilitySelectionDelay ?: Duration.ZERO
        }
        if (options.sourceReadiness == InputReadinessPolicyEnum.WAIT_UNTIL_READY ||
            options.sourceReadiness == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE
        ) {
            allowance += options.readinessTimeout ?: throw ActionInputRejected("缺少来源就绪等待上限")
        }
        if (targets > 1 || targets == 1 && options.checkTarget == true) {
            val timeout = options.targetTimeout ?: throw ActionInputRejected("缺少目标检查等待上限")
            allowance += timeout.multipliedBy(2L * targets - 1)
        }
        return allowance
    }

    fun tracksAcceptance(action: GameAction, confirmation: ConfirmationOptions): Boolean =
        action is GameAction.UsePower && confirmation.log == false && confirmation.visual == true

    fun logTracking(action: GameAction, confirmation: ConfirmationOptions): LogTrackingEnum = when {
        confirmation.log == true -> LogTrackingEnum.CONFIRMATION
        tracksAcceptance(action, confirmation) -> LogTrackingEnum.ACCEPTANCE
        else -> LogTrackingEnum.NONE
    }

    fun <T> awaitChooseOneReady(
        options: InteractionOptions,
        checkAllowed: () -> Unit,
        warn: (String) -> Unit,
        prepare: () -> T,
        sample: (T) -> Boolean?,
        close: (T) -> Unit = {},
    ) {
        val policy = options.sourceReadiness
        if (policy == InputReadinessPolicyEnum.IGNORE) return
        checkAllowed()
        val visual = try {
            prepare()
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is InterruptedException || failure is ActionInputRejected)
                throw failure
            warn("跳过抉择就绪检查：${failure.message}")
            return
        }
        try {
            val timeout = requireNotNull(options.readinessTimeout).toNanos()
            val started = System.nanoTime()
            while (true) {
                checkAllowed()
                val ready = sample(visual)
                val remaining = timeout - (System.nanoTime() - started)
                when (choiceReadiness(policy, ready, timedOut = remaining <= 0)) {
                    ChoiceReadinessEnum.READY -> return
                    ChoiceReadinessEnum.WAIT -> TimeUnit.NANOSECONDS.sleep(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(33)))
                    ChoiceReadinessEnum.PROCEED -> {
                        warn("等待抉择就绪超时，按配置继续操作")
                        return
                    }
                    ChoiceReadinessEnum.NOT_READY -> throw ActionInputRejected("抉择尚未就绪")
                    ChoiceReadinessEnum.TIMED_OUT -> throw ActionInputRejected("等待抉择就绪超时")
                    ChoiceReadinessEnum.NO_FRAME -> throw ActionInputRejected("未取得抉择界面的有效画面")
                }
            }
        } finally {
            close(visual)
        }
    }

    fun choiceReadiness(
        policy: InputReadinessPolicyEnum?,
        ready: Boolean? = null,
        timedOut: Boolean = false,
        missingRule: Boolean = false,
    ): ChoiceReadinessEnum = when {
        policy == InputReadinessPolicyEnum.IGNORE -> ChoiceReadinessEnum.READY
        missingRule -> ChoiceReadinessEnum.PROCEED

        ready == true -> ChoiceReadinessEnum.READY
        ready == null -> if (timedOut) ChoiceReadinessEnum.NO_FRAME else ChoiceReadinessEnum.WAIT
        policy == InputReadinessPolicyEnum.REQUIRE_READY -> ChoiceReadinessEnum.NOT_READY
        !timedOut -> ChoiceReadinessEnum.WAIT
        policy == InputReadinessPolicyEnum.WAIT_THEN_EXECUTE -> ChoiceReadinessEnum.PROCEED
        else -> ChoiceReadinessEnum.TIMED_OUT
    }
}
