package club.xiaojiawei.hs.app.enums

/**
 * @author 肖嘉威
 * @date 2026/1/22 16:08
 */
enum class SoftProtectedModeEnum(val comment: String) {
    NONE("禁用"),
    NORMAL("普通"),
    STRONG("强力"),
    ;

    override fun toString(): String = comment
}
