package club.xiaojiawei.hs.app.auth

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase.SECURITY_ATTRIBUTES
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinNT.HANDLEByReference
import com.sun.jna.platform.win32.WinNT.TOKEN_USER
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.Closeable

/**
 * 当前 Windows 用户的命名管道访问权限
 * @author 肖嘉威
 * @date 2026/11/9 10:32
 */
internal class AuthPipeSecurity : Closeable {
    private interface SecurityApi : StdCallLibrary {
        fun ConvertSidToStringSid(sid: Pointer, text: PointerByReference): Boolean
        fun ConvertStringSecurityDescriptorToSecurityDescriptor(
            text: String, revision: Int, descriptor: PointerByReference, size: IntByReference?
        ): Boolean
    }

    private val descriptor: Pointer
    val attributes: SECURITY_ATTRIBUTES

    init {
        val api = Native.load("advapi32", SecurityApi::class.java, W32APIOptions.DEFAULT_OPTIONS)
        val token = HANDLEByReference()
        if (!Advapi32.INSTANCE.OpenProcessToken(Kernel32.INSTANCE.GetCurrentProcess(), WinNT.TOKEN_QUERY, token))
            AuthTransport.fail("PIPE_SECURITY_FAILED")
        val sid = PointerByReference()
        try {
            val length = IntByReference()
            Advapi32.INSTANCE.GetTokenInformation(token.value, WinNT.TOKEN_INFORMATION_CLASS.TokenUser, null, 0, length)
            if (length.value <= 0) AuthTransport.fail("PIPE_SECURITY_FAILED")
            val user = TOKEN_USER(length.value)
            if (!Advapi32.INSTANCE.GetTokenInformation(
                    token.value,
                    WinNT.TOKEN_INFORMATION_CLASS.TokenUser,
                    user,
                    length.value,
                    length
                ) ||
                !api.ConvertSidToStringSid(user.User.Sid.pointer, sid)
            )
                AuthTransport.fail("PIPE_SECURITY_FAILED")
            val pointer = PointerByReference()
            val sddl = "D:(A;;GA;;;SY)(A;;GA;;;BA)(A;;GA;;;" + sid.value.getWideString(0) + ")"
            if (!api.ConvertStringSecurityDescriptorToSecurityDescriptor(sddl, 1, pointer, null))
                AuthTransport.fail("PIPE_SECURITY_FAILED")
            descriptor = pointer.value
            attributes = SECURITY_ATTRIBUTES().also {
                it.dwLength = DWORD(it.size().toLong())
                it.lpSecurityDescriptor = descriptor
                it.bInheritHandle = false
                it.write()
            }
        } finally {
            sid.value?.let { Kernel32.INSTANCE.LocalFree(it) }
            Kernel32.INSTANCE.CloseHandle(token.value)
        }
    }

    override fun close() {
        Kernel32.INSTANCE.LocalFree(descriptor)
    }
}
