package club.xiaojiawei.hs.app.dll

import club.xiaojiawei.hs.app.consts.LIB_UI_AUTOMATION_FILE
import club.xiaojiawei.hs.app.utils.SystemUtil
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.IOException

/**
 * Windows UI Automation 的原生接口
 * @author 肖嘉威
 * @date 2026/11/9 17:27
 */
internal interface UiAutomationDll : Library {
    fun UiaCreateContext(output: PointerByReference): Int
    fun UiaDestroyContext(context: Pointer): Int
    fun UiaReleaseElement(context: Pointer, element: Pointer): Int
    fun UiaRetainElement(context: Pointer, element: Pointer): Int
    fun UiaElementFromHandle(context: Pointer, window: HWND, output: PointerByReference): Int
    fun UiaFind(
        context: Pointer,
        root: Pointer,
        property: Int,
        text: WString,
        controlType: Int,
        output: PointerByReference
    ): Int

    fun UiaNavigate(context: Pointer, element: Pointer, direction: Int, output: PointerByReference): Int
    fun UiaGetString(
        context: Pointer,
        element: Pointer,
        property: Int,
        buffer: CharArray?,
        capacity: Int,
        required: IntByReference
    ): Int

    fun UiaGetInt(context: Pointer, element: Pointer, property: Int, output: IntByReference): Int
    fun UiaInvoke(context: Pointer, element: Pointer): Int
    fun UiaToggle(context: Pointer, element: Pointer): Int
    fun UiaGetToggleState(context: Pointer, element: Pointer, output: IntByReference): Int

    companion object {
        val instance: UiAutomationDll by lazy {
            val file = SystemUtil.findDllFile(LIB_UI_AUTOMATION_FILE).getOrThrow()
            try {
                Native.load(file.absolutePath, UiAutomationDll::class.java)
            } catch (failure: LinkageError) {
                throw IOException("UI Automation 组件无法加载：${failure.message}", failure)
            }
        }
    }
}
