package club.xiaojiawei.hs.app.dll

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.LIB_CAPTURE_READER_FILE
import club.xiaojiawei.hs.app.utils.SystemUtil
import java.nio.ByteBuffer

/**
 * @author 肖嘉威
 * @date 2025/8/21 8:39
 */
object CaptureReader {

    init {
        SystemUtil.findDllFile(LIB_CAPTURE_READER_FILE).onSuccess {
            System.load(it.absolutePath)
        }.onFailure {
            log.error { it }
        }
    }

    external fun nativeInit(): Long
    external fun nativeTryRead(handle: Long, buffer: ByteBuffer): Boolean
    external fun nativeWaitAndRead(handle: Long, buffer: ByteBuffer, timeoutMs: Int): Boolean
    external fun nativeWaitForNewFrame(handle: Long, buffer: ByteBuffer, timeoutMs: Int): Boolean
    external fun nativeGetFrameInfo(handle: Long): IntArray?
    external fun nativeGetStats(handle: Long): IntArray?
    external fun nativeDestroy(handle: Long)

}