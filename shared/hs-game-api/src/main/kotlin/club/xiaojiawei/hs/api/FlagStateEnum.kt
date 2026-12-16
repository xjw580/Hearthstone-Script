package club.xiaojiawei.hs.api

/**
 * 布尔观测状态。否定 isTrue 包含 FALSE 与 UNKNOWN；明确判断假须使用 isFalse。
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class FlagStateEnum {
    TRUE, FALSE, UNKNOWN;
    /**
     * 状态是否为 TRUE。
     */
    val isTrue: Boolean
        get() = this == TRUE
    /**
     * 状态是否为 FALSE。
     */
    val isFalse: Boolean
        get() = this == FALSE
    /**
     * 状态是否已知。
     */
    val isKnown: Boolean
        get() = this != UNKNOWN
    /**
     * 状态是否未知。
     */
    val isUnknown: Boolean
        get() = this == UNKNOWN
    companion object {
        /**
         * 将可空布尔值转换为对应状态；null 表示 UNKNOWN。
         */
        fun from(value: Boolean?): FlagStateEnum =
            when (value) { true -> TRUE; false -> FALSE; null -> UNKNOWN }
    }
}
