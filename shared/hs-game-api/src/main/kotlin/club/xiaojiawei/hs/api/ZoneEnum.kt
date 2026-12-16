package club.xiaojiawei.hs.api


/**
 * 游戏实体所在的协议区域。
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class ZoneEnum {

    /**
     * 协议中的无效区域标记。
     */
    INVALID,

    /**
     * 场上区域，包含随从、英雄、英雄技能、武器和地标等实体。
     */
    PLAY,

    /**
     * 牌库。
     */
    DECK,

    /**
     * 手牌。
     */
    HAND,

    /**
     * 墓地区，存放死亡、使用或弃掉的卡牌。
     */
    GRAVEYARD,

    /**
     * 已移出游戏的实体所在区域。
     */
    REMOVEDFROMGAME,

    /**
     * 暂存区，用于发现候选等临时实体。
     */
    SETASIDE,

    /**
     * 奥秘区域，也用于任务等卡牌。
     */
    SECRET,

    /**
     * 佣兵战纪的技能区域。
     */
    LETTUCE_ABILITY,

    /**
     * 装饰实体所在区域，例如宠物。
     */
    COSMETIC,

    /**
     * 未识别的区域。
     */
    UNKNOWN;

    companion object {
        /**
         * 按区分大小写的协议名称解析区域；null 或无法识别的名称返回 UNKNOWN。
         */
        fun fromTag(value: String?): ZoneEnum = if (value == null) UNKNOWN else
            try {
                valueOf(value)
            } catch (_: IllegalArgumentException) {
                UNKNOWN
            }
    }
}
