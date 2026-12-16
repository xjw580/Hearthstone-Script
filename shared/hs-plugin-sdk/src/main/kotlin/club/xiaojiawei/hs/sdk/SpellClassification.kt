package club.xiaojiawei.hs.sdk

/**
 * 宿主提供的法术效果分类。
 * @author 肖嘉威
 * @date 2026/11/7 13:34
 */
fun interface SpellClassification {
    /**
     * 按卡牌编号查询法术效果类别。
     */
    fun classify(cardId: String): SpellTypeEnum

    /**
     * 判断手牌法术是否适合施放给酒馆中的友方随从以提供增益。
     * 宿主可根据卡面解析普通法术衍生牌。默认实现仅查询酒馆法术。
     */
    fun isBattlegroundsMinionBuff(card: CardDefinition): Boolean =
        card.type == "BATTLEGROUND_SPELL" && classify(card.cardId) == SpellTypeEnum.BUFF

    companion object {
        /**
         * 未接入分类服务时使用的实现；调用会抛出 UnsupportedOperationException。
         */
        val UNAVAILABLE = SpellClassification { throw UnsupportedOperationException("宿主未提供法术分类") }
    }
}

/**
 * 法术描述中的直接效果类别。
 * @author 肖嘉威
 * @date 2026/11/7 13:34
 */
enum class SpellTypeEnum {
    BUFF,
    DAMAGE,
    BUFF_AND_DAMAGE,
    OTHER,
    UNKNOWN,
    NOT_SPELL,
}
