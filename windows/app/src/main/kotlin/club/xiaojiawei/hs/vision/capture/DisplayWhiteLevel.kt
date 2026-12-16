package club.xiaojiawei.hs.vision.capture

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary

/**
 * 读取窗口所在显示器的 SDR 参考白亮度
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
internal object DisplayWhiteLevel {
    private const val DEFAULT_NITS = 80f
    private const val ACTIVE_PATHS = 2
    private const val INSUFFICIENT_BUFFER = 122
    private const val SOURCE_NAME = 1
    private const val ADVANCED_COLOR = 9
    private const val SDR_WHITE_LEVEL = 11
    private const val ADVANCED_COLOR_ENABLED = 2

    // Win32 DISPLAYCONFIG 结构的固定字段布局；模式信息仅作为 QueryDisplayConfig 输出缓冲区。
    private const val PATH_INFO_SIZE = 72L
    private const val MODE_INFO_SIZE = 64L
    private const val SOURCE_ADAPTER = 0L
    private const val SOURCE_ID = 8L
    private const val TARGET_ADAPTER = 20L
    private const val TARGET_ID = 28L
    private const val HEADER_TYPE = 0L
    private const val HEADER_SIZE = 4L
    private const val HEADER_ADAPTER = 8L
    private const val HEADER_ID = 16L
    private const val DEVICE_DATA = 20L
    private const val SOURCE_NAME_SIZE = 84L
    private const val ADVANCED_COLOR_SIZE = 32L
    private const val WHITE_LEVEL_SIZE = 24L

    private interface DisplayApi : StdCallLibrary {
        fun GetDisplayConfigBufferSizes(flags: Int, pathCount: IntByReference, modeCount: IntByReference): Int
        fun QueryDisplayConfig(
            flags: Int, pathCount: IntByReference, paths: Pointer,
            modeCount: IntByReference, modes: Pointer, topologyId: Pointer?
        ): Int

        fun DisplayConfigGetDeviceInfo(packet: Pointer): Int
    }

    private val api: DisplayApi by lazy { Native.load("user32", DisplayApi::class.java) }

    /**
     * 查询失败或显示器未启用高级颜色时返回 80 nit。
     */
    fun read(hwnd: Pointer): Float {
        try {
            val monitor = User32.INSTANCE.MonitorFromWindow(HWND(hwnd), WinUser.MONITOR_DEFAULTTONEAREST)
            val info = WinUser.MONITORINFOEX()
            if (!User32.INSTANCE.GetMonitorInfo(monitor, info).booleanValue()) return DEFAULT_NITS
            val deviceName = Native.toString(info.szDevice)
            repeat(3) {
                val pathCount = IntByReference()
                val modeCount = IntByReference()
                if (api.GetDisplayConfigBufferSizes(ACTIVE_PATHS, pathCount, modeCount) != 0 ||
                    pathCount.value <= 0 || modeCount.value <= 0
                ) return DEFAULT_NITS
                Memory(pathCount.value.toLong() * PATH_INFO_SIZE).use { paths ->
                    Memory(modeCount.value.toLong() * MODE_INFO_SIZE).use { modes ->
                        val status = api.QueryDisplayConfig(ACTIVE_PATHS, pathCount, paths, modeCount, modes, null)
                        if (status == INSUFFICIENT_BUFFER) return@repeat
                        if (status != 0) return DEFAULT_NITS
                        for (index in 0 until pathCount.value) {
                            val path = paths.share(index * PATH_INFO_SIZE)
                            devicePacket(
                                SOURCE_NAME,
                                SOURCE_NAME_SIZE,
                                path.getLong(SOURCE_ADAPTER),
                                path.getInt(SOURCE_ID)
                            ).use { source ->
                                if (api.DisplayConfigGetDeviceInfo(source) != 0 || source.getWideString(DEVICE_DATA) != deviceName) continue
                            }
                            val adapter = path.getLong(TARGET_ADAPTER)
                            val targetId = path.getInt(TARGET_ID)
                            devicePacket(ADVANCED_COLOR, ADVANCED_COLOR_SIZE, adapter, targetId).use { color ->
                                if (api.DisplayConfigGetDeviceInfo(color) == 0 &&
                                    color.getInt(DEVICE_DATA) and ADVANCED_COLOR_ENABLED == 0
                                ) return DEFAULT_NITS
                            }
                            devicePacket(SDR_WHITE_LEVEL, WHITE_LEVEL_SIZE, adapter, targetId).use { white ->
                                if (api.DisplayConfigGetDeviceInfo(white) == 0) {
                                    val nits = Integer.toUnsignedLong(white.getInt(DEVICE_DATA)) * DEFAULT_NITS / 1000f
                                    if (nits in 1f..10000f) return nits
                                }
                            }
                        }
                        return DEFAULT_NITS
                    }
                }
            }
        } catch (_: RuntimeException) {
            return DEFAULT_NITS
        } catch (_: LinkageError) {
            return DEFAULT_NITS
        }
        return DEFAULT_NITS
    }

    private fun devicePacket(type: Int, size: Long, adapter: Long, id: Int): Memory = Memory(size).apply {
        clear()
        setInt(HEADER_TYPE, type)
        setInt(HEADER_SIZE, size.toInt())
        setLong(HEADER_ADAPTER, adapter)
        setInt(HEADER_ID, id)
    }
}

