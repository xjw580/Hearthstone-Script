package club.xiaojiawei.hs.api


/**
 * 已观测的实体类型；未知值不能作为推断行为权限的依据。
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class CardTypeEnum {

    INVALID, GAME, PLAYER, HERO, MINION, SPELL, ENCHANTMENT, WEAPON, ITEM, TOKEN,
    HERO_POWER, LOCATION, BLANK, GAME_MODE_BUTTON, MOVE_MINION_HOVER_TARGET,
    LETTUCE_ABILITY, BATTLEGROUND_HERO_BUDDY, BATTLEGROUND_QUEST_REWARD,
    BATTLEGROUND_SPELL, BATTLEGROUND_ANOMALY, BATTLEGROUND_TRINKET, PET, UNKNOWN;
    companion object {
        /**
         * 解析协议卡牌类型；空值或无法识别的值返回 UNKNOWN。
         */
        fun fromTag(value: String?): CardTypeEnum = if (value == null) UNKNOWN else
            try { valueOf(value) } catch (_: IllegalArgumentException) { UNKNOWN }
    }
}
