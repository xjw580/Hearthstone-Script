package club.xiaojiawei.hs.host

import club.xiaojiawei.hs.sdk.RunModeEnum
import kotlin.random.Random

const val DEFAULT_DECK_POSITION = 1
val DECK_POSITION_RANGE = 1..9

/**
 * 单局计划的配置错误类型
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
enum class GamePlanFailureEnum {
    UNSUPPORTED_MODE,
    MISSING_GLOBAL_DECK,
    MISSING_RULE_DECK,
    INVALID_DECK,
}

/**
 * 无法根据当前配置准备单局计划
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class GamePlanException(val reason: GamePlanFailureEnum, message: String) : IllegalArgumentException(message)

/**
 * 准备当前规则所指定的策略和模式
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class GamePlanSelection<S : Any> internal constructor(
    val strategy: S,
    val mode: RunModeEnum,
    private val ruleDeckPositions: Set<Int>?,
) {
    fun plan(deckPositions: Set<Int>, random: Random = Random.Default): GamePlan<S> {
        if (mode == RunModeEnum.BACON) return GamePlan(strategy, mode, null)
        val candidates = ruleDeckPositions?.toList() ?: deckPositions.toList().ifEmpty { DECK_POSITION_RANGE.toList() }
        if (candidates.isEmpty()) {
            throw GamePlanException(GamePlanFailureEnum.MISSING_RULE_DECK, "当前工作规则缺少套牌位置")
        }
        if (candidates.any { it !in DECK_POSITION_RANGE }) {
            throw GamePlanException(GamePlanFailureEnum.INVALID_DECK, "请配置有效的套牌位置（1–9）")
        }
        val position = if (candidates.size == 1) candidates.single() else candidates.random(random)
        return GamePlan(strategy, mode, position)
    }
}

/**
 * 单局固定的策略、模式和套牌位置
 * @author 肖嘉威
 * @date 2026/11/27 12:29
 */
class GamePlan<S : Any> internal constructor(
    val strategy: S,
    val mode: RunModeEnum,
    val deckPosition: Int?,
) {
    companion object {
        val defaultMode = RunModeEnum.STANDARD

        fun configuredMode(value: String?): RunModeEnum? =
            if (value == null) defaultMode else RunModeEnum.fromString(value)?.takeUnless { it.disabled }

        fun <S : Any> resolveSelection(
            rule: WorkRule<*, *>?,
            strategyId: String?,
            mode: RunModeEnum?,
            findStrategy: (String) -> S?,
            supports: (S, RunModeEnum) -> Boolean,
        ): GamePlanSelection<S> {
            val key = rule?.strategyId ?: strategyId
            val strategy = key?.takeIf { it.isNotBlank() }?.let(findStrategy)
                ?: error("未配置可用的统一策略，请重新选择插件和策略")
            val effectiveMode = rule?.runMode ?: mode ?: error("请选择运行模式")
            if (effectiveMode.disabled) {
                throw GamePlanException(GamePlanFailureEnum.UNSUPPORTED_MODE, "运行模式已禁用：${effectiveMode.comment}")
            }
            if (!supports(strategy, effectiveMode)) {
                throw GamePlanException(
                    GamePlanFailureEnum.UNSUPPORTED_MODE, "策略不支持当前宿主模式：${effectiveMode.comment}",
                )
            }
            return GamePlanSelection(strategy, effectiveMode, rule?.deckPos)
        }

        fun <S : Any> resolve(
            rule: WorkRule<*, *>?,
            strategyId: String?,
            mode: RunModeEnum?,
            deckPositions: Set<Int>,
            findStrategy: (String) -> S?,
            supports: (S, RunModeEnum) -> Boolean,
            random: Random = Random.Default,
        ): GamePlan<S> = resolveSelection(rule, strategyId, mode, findStrategy, supports).plan(deckPositions, random)
    }
}
