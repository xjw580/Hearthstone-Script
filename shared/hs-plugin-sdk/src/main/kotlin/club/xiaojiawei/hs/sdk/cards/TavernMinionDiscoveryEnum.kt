package club.xiaojiawei.hs.sdk.cards

/**
 * 酒馆随从和法术提供的特殊发现及黑暗之赐选择。
 * @author 肖嘉威
 * @date 2026/12/2 18:00
 */
enum class TavernMinionDiscoveryEnum : Effect {
    /**
     * 发现与所选友方随从至少共享一种类型的随从。
     */
    SAME_TYPE,

    /**
     * 发现一张在小型时空扭曲酒馆中售价为两枚标记的随从。
     */
    MINOR_TIMEWARP_TWO_CHRONUM,

    /**
     * 发现一张在大型时空扭曲酒馆中售价为两枚标记的随从或酒馆法术。
     */
    MAJOR_TIMEWARP_TWO_CHRONUM,

    /**
     * 发现具有黑暗之赐且符合己方主要随从类型的随从，最低等级由来源的第二个脚本参数给出。
     */
    DARK_GIFT_MAJORITY_TYPE,

    /**
     * 发现一个具有黑暗之赐的随从，确切等级由来源的第一个脚本参数给出。
     */
    DARK_GIFT_AT_TIER,

    /**
     * 发现一个具有黑暗之赐的己方主要类型随从，无最低等级要求。
     */
    DARK_GIFT_MAJORITY_ANY_TIER,

    /**
     * 发现一个具有黑暗之赐的六级随从。
     */
    DARK_GIFT_TIER_SIX,

    /**
     * 获取所选随从的原始复制，并选择该复制获得的黑暗之赐。
     */
    DARK_GIFT_PLAIN_COPY,
}
