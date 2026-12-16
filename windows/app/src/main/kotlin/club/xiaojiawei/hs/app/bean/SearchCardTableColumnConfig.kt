package club.xiaojiawei.hs.app.bean

/**
 * 卡牌资料表的显示列设置。
 * @author 肖嘉威
 * @date 2026/10/26
 */
data class SearchCardTableColumnConfig(
    val no: Boolean = false,
    val cardId: Boolean = false,
    val name: Boolean = true,
    val attack: Boolean = true,
    val health: Boolean = true,
    val cost: Boolean = true,
    val text: Boolean = true,
    val type: Boolean = false,
    val cardSet: Boolean = false,
    val mode: Boolean = false,
)
