package club.xiaojiawei.hs.app.dll

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.LIB_LOG_READER_FILE
import club.xiaojiawei.hs.app.utils.SystemUtil

/**
 * 应用原生日志接口，加载配套读取库并提供独立的原始日志读取句柄。
 * @author 肖嘉威
 * @date 2025/9/10 22:12
 */
object LogReader {

    init {
        SystemUtil.findDllFile(LIB_LOG_READER_FILE).onSuccess {
            System.load(it.absolutePath)
        }.onFailure {
            log.error { it }
        }
    }

    /**
     * 原始日志读取器独立持有映射，返回原始字节及原子读取的范围元数据。
     */
    external fun nativeOpenRawChannel(pid: Int, filename: String): Long
    external fun nativeReadRaw(readerId: Long, identity: LongArray?, position: Long, maxBytes: Int): ByteArray
    external fun nativeCloseRawChannel(readerId: Long)

}
