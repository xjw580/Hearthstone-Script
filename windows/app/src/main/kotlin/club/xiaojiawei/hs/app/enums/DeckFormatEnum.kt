package club.xiaojiawei.hs.app.enums

/**
 * 卡组格式枚举
 * @author 肖嘉威
 * @date 2026/11/9 17:39
 */
enum class DeckFormatEnum(val value: Int) {
    UNKNOWN(0),
    WILD(1),
    STANDARD(2),
    CLASSIC(3),
    TWIST(4);

    companion object {
        fun fromValue(value: Int): DeckFormatEnum = entries.find { it.value == value } ?: UNKNOWN
    }
}
