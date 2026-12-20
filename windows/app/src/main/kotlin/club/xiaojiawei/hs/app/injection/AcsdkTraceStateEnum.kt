package club.xiaojiawei.hs.app.injection

/**
 * 游戏 ACSDK Hook 运行状态
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
enum class AcsdkTraceStateEnum(val code: Int) {
    QUERY_FAILED(-1),
    DISABLED(0),
    WAITING_FOR_SDK(1),
    INSTALLING(2),
    INSTALLED(3),
    FAILED(4),
    PARTIAL(5),
    ;

    companion object {
        fun fromCode(code: Int): AcsdkTraceStateEnum = entries.firstOrNull { it.code == code } ?: QUERY_FAILED
    }
}
