package club.xiaojiawei.hs.app.injection

import club.xiaojiawei.hs.app.dll.KernelExDll
import com.sun.jna.Pointer
import com.sun.jna.WString

/**
 * 游戏 ACSDK Hook 状态读取器
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
object AcsdkTraceStateReader {
    private const val STRUCT_SIZE = 20
    private const val MAGIC = 0x54534341
    private const val STATE_OFFSET = 16L

    fun read(processId: Int): AcsdkTraceStateEnum {
        val view = readAcsdkState(
            mappingName = "Local\\hs-script-acsdk-trace-state-$processId",
            processId = processId,
            structSize = STRUCT_SIZE,
            magic = MAGIC,
        ) ?: return AcsdkTraceStateEnum.QUERY_FAILED
        return try {
            AcsdkTraceStateEnum.fromCode(view.getInt(STATE_OFFSET))
        } finally {
            closeAcsdkState(view)
        }
    }
}

internal fun readAcsdkState(
    mappingName: String,
    processId: Int,
    structSize: Int,
    magic: Int,
): Pointer? {
    val kernel = KernelExDll.INSTANCE
    val mapping = kernel.OpenFileMappingW(KernelExDll.FILE_MAP_READ, false, WString(mappingName)) ?: return null
    val view = kernel.MapViewOfFile(mapping.pointer, KernelExDll.FILE_MAP_READ, 0, 0, structSize)
    kernel.CloseHandle(mapping.pointer)
    if (view == null) return null
    if (view.getInt(0) != structSize ||
        view.getInt(4) != magic ||
        view.getInt(8) != 1 ||
        view.getInt(12) != processId
    ) {
        kernel.UnmapViewOfFile(view)
        return null
    }
    return view
}

internal fun closeAcsdkState(view: Pointer) {
    KernelExDll.INSTANCE.UnmapViewOfFile(view)
}
