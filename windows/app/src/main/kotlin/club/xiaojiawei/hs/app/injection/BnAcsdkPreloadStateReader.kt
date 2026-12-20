package club.xiaojiawei.hs.app.injection

/**
 * 战网 ACSDK 提前注入状态读取器
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
object BnAcsdkPreloadStateReader {
    private const val STRUCT_SIZE = 24
    private const val MAGIC = 0x4E425341
    private const val STATE_OFFSET = 16L
    private const val ERROR_OFFSET = 20L

    fun read(processId: Int): BnAcsdkPreloadStatus {
        val view = readAcsdkState(
            mappingName = "Local\\hs-bn-acsdk-preload-state-$processId",
            processId = processId,
            structSize = STRUCT_SIZE,
            magic = MAGIC,
        ) ?: return BnAcsdkPreloadStatus(BnAcsdkPreloadStateEnum.QUERY_FAILED, 0)
        return try {
            BnAcsdkPreloadStatus(
                state = BnAcsdkPreloadStateEnum.fromCode(view.getInt(STATE_OFFSET)),
                error = view.getInt(ERROR_OFFSET),
            )
        } finally {
            closeAcsdkState(view)
        }
    }
}

/**
 * 战网 ACSDK 提前注入状态与错误码
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
data class BnAcsdkPreloadStatus(
    val state: BnAcsdkPreloadStateEnum,
    val error: Int,
)
