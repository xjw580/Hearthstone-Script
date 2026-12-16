package club.xiaojiawei.hs.api

/**
 * 时间线选择的协议卡牌。
 * @author 肖嘉威
 * @date 2026/11/16 21:41
 */
enum class TimelineChoiceEnum(val cardId: String) {
    KEEP("TIME_000ta"),
    REWIND("TIME_000tb");

    companion object {
        /**
         * 根据卡牌编号查找时间线选项；未匹配时返回 null。
         */
        fun fromCardId(cardId: String?): TimelineChoiceEnum? = entries.firstOrNull { it.cardId == cardId }
    }
}
