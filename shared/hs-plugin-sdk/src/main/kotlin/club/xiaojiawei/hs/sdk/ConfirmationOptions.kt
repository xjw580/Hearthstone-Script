package club.xiaojiawei.hs.sdk

/**
 * 单次请求需要的确认方式
 * @author 肖嘉威
 * @date 2026/10/28 14:45
 */
data class ConfirmationOptions(
    /**
     * 是否要求日志确认；null 继承宿主设置，false 明确关闭此确认方式。
     */
    val log: Boolean? = null,
    /**
     * 是否要求视觉确认；null 继承宿主设置，false 明确关闭此确认方式。
     */
    val visual: Boolean? = null,
)

/**
 * 本次请求实际获得的确认结果
 * @author 肖嘉威
 * @date 2026/10/28 14:45
 */
data class ConfirmationEvidence(
    /**
     * 是否已经取得日志确认；false 仅表示没有该确认依据。
     */
    val log: Boolean = false,
    /**
     * 是否已经取得视觉确认；false 仅表示没有该确认依据。
     */
    val visual: Boolean = false,
)
