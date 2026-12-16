package club.xiaojiawei.hs.api

/**
 * 已观测的主种族 CARDRACE
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class CardRaceEnum {
    /**
     * 无效。
     */
    INVALID,

    /**
     * 血精灵。
     */
    BLOODELF,

    /**
     * 德莱尼。
     */
    DRAENEI,

    /**
     * 矮人。
     */
    DWARF,

    /**
     * 侏儒。
     */
    GNOME,

    /**
     * 地精。
     */
    GOBLIN,

    /**
     * 人类。
     */
    HUMAN,

    /**
     * 暗夜精灵。
     */
    NIGHTELF,

    /**
     * 兽人。
     */
    ORC,

    /**
     * 牛头人。
     */
    TAUREN,

    /**
     * 巨魔。
     */
    TROLL,

    /**
     * 亡灵。
     */
    UNDEAD,

    /**
     * 狼人。
     */
    WORGEN,

    /**
     * 地精（GOBLIN2）。
     */
    GOBLIN2,

    /**
     * 鱼人。
     */
    MURLOC,

    /**
     * 恶魔。
     */
    DEMON,

    /**
     * 天灾军团。
     */
    SCOURGE,

    /**
     * 机械。
     */
    MECHANICAL,

    /**
     * 元素。
     */
    ELEMENTAL,

    /**
     * 食人魔。
     */
    OGRE,

    /**
     * 野兽。
     */
    BEAST,

    /**
     * 图腾。
     */
    TOTEM,

    /**
     * 蛛魔。
     */
    NERUBIAN,

    /**
     * 海盗。
     */
    PIRATE,

    /**
     * 龙。
     */
    DRAGON,

    /**
     * 空白。
     */
    BLANK,

    /**
     * 全部种族。
     */
    ALL,

    /**
     * 蛋。
     */
    EGG,

    /**
     * 野猪人。
     */
    QUILBOAR,

    /**
     * 半人马。
     */
    CENTAUR,

    /**
     * 熊怪。
     */
    FURBOLG,

    /**
     * 高等精灵。
     */
    HIGHELF,

    /**
     * 树人。
     */
    TREANT,

    /**
     * 枭兽。
     */
    OWLKIN,

    /**
     * 半兽人。
     */
    HALFORC,

    /**
     * 锁。
     */
    LOCK,

    /**
     * 纳迦。
     */
    NAGA,

    /**
     * 上古之神。
     */
    OLDGOD,

    /**
     * 熊猫人。
     */
    PANDAREN,

    /**
     * 戈隆。
     */
    GRONN,

    /**
     * 天神。
     */
    CELESTIAL,

    /**
     * 豺狼人。
     */
    GNOLL,

    /**
     * 魔像。
     */
    GOLEM,

    /**
     * 鹰身人。
     */
    HARPY,

    /**
     * 狐人。
     */
    VULPERA,

    /**
     * 畸变怪。
     */
    ABERRATION,

    /**
     * 野兽的旧拼写；当前客户端使用 BEAST。
     */
    PET,

    /**
     * 未知种族。
     */
    UNKNOWN;

    companion object {
        /**
         * 解析协议种族名称；空值或无法识别的值返回 UNKNOWN。
         */
        fun fromTag(value: String?): CardRaceEnum {
            if (value == null) return UNKNOWN
            try {
                return valueOf(value)
            } catch (unrecognized: IllegalArgumentException) {
                return UNKNOWN
            }
        }
    }
}
