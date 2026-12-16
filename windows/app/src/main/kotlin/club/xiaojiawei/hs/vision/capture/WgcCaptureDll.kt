package club.xiaojiawei.hs.vision.capture

import club.xiaojiawei.hs.app.consts.LIB_WGC_CAPTURE_FILE
import club.xiaojiawei.hs.app.utils.SystemUtil
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.io.IOException

/**
 * Windows 窗口采集的常驻内存会话接口
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
internal interface WgcCaptureDll : Library {
    fun wgcCreate(hwnd: Pointer, hdrToSdr: Int, referenceWhiteNits: Float): Pointer?
    fun wgcTryAcquire(handle: Pointer, frame: WgcNativeFrame, owner: com.sun.jna.ptr.PointerByReference): Int
    fun wgcReleaseFrame(owner: Pointer)
    fun wgcClose(handle: Pointer)
    fun wgcLastError(): Pointer?

    companion object {
        val instance: WgcCaptureDll by lazy {
            val file = SystemUtil.findDllFile(LIB_WGC_CAPTURE_FILE).getOrThrow()
            try {
                Native.load(file.absolutePath, WgcCaptureDll::class.java)
            } catch (failure: LinkageError) {
                throw IOException("窗口采集组件无法加载：${failure.message}", failure)
            }
        }
    }
}

/**
 * 原生窗口采集返回的客户区帧
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
@Structure.FieldOrder("data", "width", "height", "rowPitch", "format", "sequence", "systemRelativeTime100ns")
internal class WgcNativeFrame : Structure() {
    @JvmField
    var data: Pointer? = null

    @JvmField
    var width: Int = 0

    @JvmField
    var height: Int = 0

    @JvmField
    var rowPitch: Int = 0

    @JvmField
    var format: Int = 0

    @JvmField
    var sequence: Long = 0

    @JvmField
    var systemRelativeTime100ns: Long = 0
}
