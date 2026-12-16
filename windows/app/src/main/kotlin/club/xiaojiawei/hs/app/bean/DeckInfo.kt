package club.xiaojiawei.hs.app.bean

import club.xiaojiawei.hs.app.enums.DeckFormatEnum

/**
 * 解析后的卡组信息
 * @param format 卡组格式（标准/狂野等）
 * @param heroes 英雄的dbfId列表
 * @param cards 卡牌列表
 * @author 肖嘉威
 * @date 2026/11/9 17:39
 */
data class DeckInfo(
    val format: DeckFormatEnum,
    val heroes: List<Int>,
    val cards: List<DeckCardInfo>
)
