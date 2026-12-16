package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.EntityId
import java.time.Duration

/**
 * 宿主提供的实时观测与就绪等待
 * @author 肖嘉威
 * @date 2026/10/28 21:24
 */
interface DecisionObservations {
    /**
     * 获取根据游戏日志估算的当前回合剩余时间，单位为秒；无法确定时返回正无穷大。
     */
    fun remainingTurnTime(): Double = Double.POSITIVE_INFINITY

    /**
     * 获取当前日志、历史和视觉信息组成的一份固定观测。
     */
    fun observe(): GameObservation

    /**
     * 等待来源实体的指定操作就绪，最多等待 [timeout]；返回结果而不执行操作。
     */
    fun awaitReady(entityId: EntityId, interaction: InteractionKindEnum, timeout: Duration): AwaitReadyResult
}

/**
 * 等待来源就绪的结果
 * @author 肖嘉威
 * @date 2026/10/28 21:24
 */
sealed interface AwaitReadyResult {
    /**
     * 已观察到来源就绪；observation 是据此做出判断的观测。
     */
    data class Ready(
        /**
         * 观察到来源就绪时的观测。
         */
        val observation: GameObservation,
    ) : AwaitReadyResult

    /**
     * 等待时间已到，仍未确认就绪；observation 保留最后获得的观测。
     */
    data class TimedOut(
        /**
         * 等待期间最后取得的观测。
         */
        val observation: GameObservation,
    ) : AwaitReadyResult

    /**
     * 等待所依赖的上下文已失效，不能继续基于旧上下文操作。
     */
    data class Invalidated(
        /**
         * 上下文失效的原因。
         */
        val reason: String,
    ) : AwaitReadyResult

    /**
     * 宿主没有可用的观测能力；reason 说明具体原因。
     */
    data class Unavailable(
        /**
         * 观测能力不可用的原因。
         */
        val reason: String,
    ) : AwaitReadyResult
}

/**
 * 来源视觉检查方式
 * @author 肖嘉威
 * @date 2026/10/28 21:24
 */
enum class InputReadinessPolicyEnum {
    /**
     * 不检查来源是否可操作。
     */
    IGNORE,

    /**
     * 检查当前来源位置，未取得可操作证据时拒绝输入。
     */
    REQUIRE_READY,

    /**
     * 等待来源位置可操作，超时后拒绝输入。
     */
    WAIT_UNTIL_READY,

    /**
     * 等待来源位置可操作，超时后仍执行输入；独立启用的身份及目标检查仍须通过。
     */
    WAIT_THEN_EXECUTE
}

/**
 * 单次交互覆盖项；空值继承对应操作的默认设置
 * @author 肖嘉威
 * @date 2026/10/28 21:24
 */
data class InteractionOptions(
    /**
     * 来源就绪检查策略；null 继承宿主设置。
     */
    val sourceReadiness: InputReadinessPolicyEnum? = null,
    /**
     * 是否检查目标所在位置可指向；null 继承宿主设置。连续多目标出牌始终检查。
     */
    val checkTarget: Boolean? = null,
    /**
     * 等待来源视觉就绪的时长上限；null 继承宿主设置。
     */
    val readinessTimeout: Duration? = null,
    /**
     * 等待目标检测结果的时长上限；null 继承宿主设置。
     */
    val targetTimeout: Duration? = null,
    /**
     * 选择随从能力后、定位并点击目标前的等待时长；零表示不等待，空值使用宿主默认值。
     */
    val abilitySelectionDelay: Duration? = null,
    /**
     * 是否在来源位置匹配卡牌原画；独立于来源就绪策略，null 继承宿主设置。
     */
    val checkIdentity: Boolean? = null,
) {
    init {
        require(abilitySelectionDelay?.isNegative != true) { "能力选择后的等待时长不能为负数" }
    }
}
