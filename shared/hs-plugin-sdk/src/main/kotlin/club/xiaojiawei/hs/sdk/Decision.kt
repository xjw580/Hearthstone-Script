package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.GameAction
import java.time.Duration

/**
 * 仅含数据的策略结果，由宿主安排调度和执行。
 * @author 肖嘉威
 * @date 2026/10/24
 */
sealed interface Decision {
    /**
     * 单个动作意图；宿主在执行前附上本次决策的输入版本。
     * confirmationTimeout 是进入日志确认阶段后的等待时间，不是策略决策预算。
     * 未指定时使用宿主策略设置中的默认时间。
     * confirmation 为空时使用宿主中对应操作的默认确认设置。
     */
    data class Action(
        /**
         * 准备交给宿主执行的动作意图。
         */
        val action: GameAction,
        /**
         * 日志确认阶段的等待时长；null 使用宿主设置。
         */
        val confirmationTimeout: Duration? = null,
        /**
         * 本次动作的确认方式；null 使用宿主设置。
         */
        val confirmation: ConfirmationOptions? = null,
        /**
         * 作出此决策所依据的观测；null 使用请求的初始观测。
         */
        val basedOn: GameObservation? = null,
        /**
         * 本次动作的交互设置；null 使用宿主设置。
         */
        val interaction: InteractionOptions? = null,
        /**
         * 默认关闭。启用时，首次发送输入前的日志版本必须与本动作依据的观测一致。
         */
        val strictMode: Boolean,
    ) : Decision {
        /**
         * 创建按当前合法性校验的动作。
         */
        constructor(
            action: GameAction,
            confirmationTimeout: Duration? = null,
            confirmation: ConfirmationOptions? = null,
            basedOn: GameObservation? = null,
            interaction: InteractionOptions? = null,
        ) : this(action, confirmationTimeout, confirmation, basedOn, interaction, false)

        /**
         * 复制动作并保留其严格模式设置。
         */
        fun copy(
            action: GameAction = this.action,
            confirmationTimeout: Duration? = this.confirmationTimeout,
            confirmation: ConfirmationOptions? = this.confirmation,
            basedOn: GameObservation? = this.basedOn,
            interaction: InteractionOptions? = this.interaction,
        ): Action = Action(action, confirmationTimeout, confirmation, basedOn, interaction, strictMode)

        /**
         * 获取准备交给宿主执行的动作意图。
         */
        fun action(): GameAction = action

        /**
         * 获取本次日志确认阶段的等待时长；null 表示采用宿主设置。
         */
        fun confirmationTimeout(): Duration? = confirmationTimeout

        /**
         * 复制此决策并设置日志确认等待时长；传 null 恢复使用宿主设置。
         */
        fun withConfirmationTimeout(timeout: Duration?): Action = copy(confirmationTimeout = timeout)

        /**
         * 复制此决策并设置确认方式；传 null 恢复使用宿主设置。
         */
        fun withConfirmation(options: ConfirmationOptions?): Action = copy(confirmation = options)
    }

    /** 当前不执行操作，下一次请求由宿主调度。 */
    data class Wait @JvmOverloads constructor(
        /**
         * 当前不执行动作的原因。
         */
        val reason: String,
        /**
         * 策略已经完成本轮招募规划时设为 true。离线模拟器可据此结算招募结束。
         */
        val recruitComplete: Boolean = false,
    ) : Decision {
        /**
         * 当前不执行动作的原因；等待后的调度由宿主负责。
         */
        fun reason(): String = reason
    }
}
