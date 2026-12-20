package club.xiaojiawei.hs.app.injection

/**
 * 战网 ACSDK 提前注入状态
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
enum class BnAcsdkPreloadStateEnum(val code: Int) {
    QUERY_FAILED(-1),
    DISABLED(0),
    INSTALLING(1),
    READY(2),
    DISABLING(3),
    FAILED(4),
    ;

    companion object {
        fun fromCode(code: Int): BnAcsdkPreloadStateEnum = entries.firstOrNull { it.code == code } ?: QUERY_FAILED
    }
}
