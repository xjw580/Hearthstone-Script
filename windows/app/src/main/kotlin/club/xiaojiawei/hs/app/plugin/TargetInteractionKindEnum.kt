package club.xiaojiawei.hs.app.plugin

/**
 * 指向阶段使用的目标边框类型
 * @author 肖嘉威
 * @date 2026/10/29 00:17
 */
enum class TargetInteractionKindEnum {
    CARD, MINION_BATTLECRY, ATTACK, POWER
}

/**
 * 已完成落位输入、尚待日志更新的随从插槽
 * @author 肖嘉威
 * @date 2026/10/29 00:17
 */
typealias TargetPlacement = club.xiaojiawei.hs.automation.InteractionSlots.TargetPlacement
