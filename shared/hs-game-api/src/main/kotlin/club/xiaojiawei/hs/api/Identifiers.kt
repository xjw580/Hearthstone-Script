/**
 * 游戏协议标识的类型别名
 * @author 肖嘉威
 * @date 2026/11/6 12:12
 */
package club.xiaojiawei.hs.api

/**
 * 对局实体 ID 的整数别名，不提供独立类型校验。
 */
typealias EntityId = Int

/**
 * 玩家的协议编号，对应 PLAYER_ID 或 CONTROLLER 标签，不是玩家实体的 EntityId。
 * Int 的类型别名，不提供独立类型校验。
 */
typealias PlayerId = Int

/**
 * 协议选择请求的编号，与 PlayerId 一起定位一次选择请求。
 * Int 的类型别名，不提供独立类型校验。
 */
typealias ChoiceId = Int

/**
 * 卡牌定义的字符串编号，例如 CS2_029；同种卡牌的不同实体可共享该编号。
 * String 的类型别名，不提供独立类型校验。
 */
typealias CardId = String

/**
 * 卡牌数据库中的整数编号，与字符串 CardId 表示不同的编号格式。
 * Int 的类型别名，不提供独立类型校验。
 */
typealias DbfId = Int

/**
 * 状态版本所属的游戏会话标识。
 * String 的类型别名，不提供独立类型校验。
 */
typealias SessionId = String

/**
 * 协议选项包的编号，用于标识一组可执行选项。
 * Long 的类型别名，不提供独立类型校验。
 */
typealias OptionsPacketId = Long
