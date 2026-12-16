/**
 * 卡牌规则与模拟实例标识的类型别名
 * @author 肖嘉威
 * @date 2026/11/6 12:12
 */
package club.xiaojiawei.hs.sdk.cards

/**
 * 模拟分支中新生成实体的编号，与实时对局的 EntityId 含义不同。
 * Long 的类型别名，不提供独立类型校验。
 */
typealias GeneratedEntityId = Long

/**
 * 卡牌能力定义的字符串标识，供规则声明与结算轨迹引用。
 * String 的类型别名，不提供独立类型校验。
 */
typealias AbilityId = String

/**
 * 模拟中具体能力实例的编号，同一 AbilityId 可对应多个实例。
 * Long 的类型别名，不提供独立类型校验。
 */
typealias AbilityInstanceId = Long

/**
 * 附魔定义的字符串标识。
 * String 的类型别名，不提供独立类型校验。
 */
typealias EnchantmentId = String

/**
 * 模拟中具体附魔实例的编号，同一 EnchantmentId 可对应多个实例。
 * Long 的类型别名，不提供独立类型校验。
 */
typealias EnchantmentInstanceId = Long

/**
 * 模拟选择中的选项标识，恢复结算时从 ChoiceRequest.options 中选取。
 * String 的类型别名，不提供独立类型校验。
 */
typealias ChoiceOptionId = String
