/**
 * 插件与决策交互标识的类型别名
 * @author 肖嘉威
 * @date 2026/11/6 12:12
 */
package club.xiaojiawei.hs.sdk

/**
 * 插件的稳定标识，用于区分插件。
 * String 的类型别名，不提供独立类型校验。
 */
typealias PluginId = String

/**
 * 插件内唯一且稳定的策略标识。
 * String 的类型别名，不提供独立类型校验。
 */
typealias StrategyId = String

/**
 * 一次策略决策请求的标识，用于关联动作反馈。
 * String 的类型别名，不提供独立类型校验。
 */
typealias DecisionId = String

/**
 * 一次动作执行的标识，用于关联执行反馈。
 * String 的类型别名，不提供独立类型校验。
 */
typealias ActionId = String

/**
 * 宿主发布的游戏观测编号。
 * Long 的类型别名，不提供独立类型校验。
 */
typealias ObservationId = Long

/**
 * 视觉观测使用的图像帧编号。
 * Long 的类型别名，不提供独立类型校验。
 */
typealias FrameId = Long

/**
 * 一次目标选择交互的标识。
 * String 的类型别名，不提供独立类型校验。
 */
typealias InteractionId = String
