package club.xiaojiawei.hs.sdk


/**
 * 一次宿主决策请求的语义类型。
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class RequestKindEnum {
    /**
     * 回合内的行动决策。
     */
    TURN,

    /**
     * 对局开始时的手牌替换决策。
     */
    MULLIGAN,

    /**
     * 发现等交互中的选项决策。
     */
    CHOICE,

    /**
     * 酒馆战棋开始时的英雄选择决策。
     */
    HERO_SELECTION,
}
