package club.xiaojiawei.hs.sdk


/**
 * 不依赖桌面框架的对局导航模式。
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class RunModeEnum(
    /**
     * 模式的中文展示名称。
     */
    val comment: String,
    /**
     * 是否禁止选择和运行该模式。
     */
    val disabled: Boolean = false,
) {
    STANDARD("标准模式"),
    WILD("狂野模式"),
    CASUAL("休闲模式"),
    TWIST("幻变模式", true),
    CLASSIC("经典模式", true),
    PRACTICE("练习模式"),
    FRIENDLY("好友对战", true),
    BACON("酒馆战棋");

    companion object {
        /**
         * 按枚举常量名精确查找模式；名称未知或为 null 时返回 null，不进行大小写转换。
         */
        fun fromString(name: String?): RunModeEnum? = entries.find { it.name == name }
    }
}
