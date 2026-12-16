package club.xiaojiawei.hs.app.enums

import club.xiaojiawei.hs.app.interfaces.Comment

/**
 * 鼠标控制模式
 * @author 肖嘉威
 * @date 2025/3/4 20:09
 */
enum class MouseControlModeEnum(val code: Int, override val comment: String) : Comment {

    MESSAGE(0, "不真实控制鼠标，需要游戏注入"),

    EVENT(1, "真实控制鼠标"),

    DRIVE(2, "通过驱动真实控制鼠标"),

    ;


    companion object {
        fun fromString(tagEnumName: String?): MouseControlModeEnum {
            if (tagEnumName.isNullOrBlank()) return MESSAGE
            return try {
                valueOf(tagEnumName.uppercase())
            } catch (_: IllegalArgumentException) {
                MESSAGE
            }
        }
    }

}
