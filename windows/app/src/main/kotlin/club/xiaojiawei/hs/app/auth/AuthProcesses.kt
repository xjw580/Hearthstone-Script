package club.xiaojiawei.hs.app.auth

import com.sun.jna.Native
import com.sun.jna.Memory
import com.sun.jna.platform.win32.IPHlpAPI
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.WbemcliUtil.WmiQuery
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.platform.win32.WinBase.FILETIME
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import java.nio.file.Path
import java.util.concurrent.Executors

/**
 * 战网进程身份及采集浏览器进程查询
 * @author 肖嘉威
 * @date 2026/11/9 10:28
 */
internal object AuthProcesses {
    private enum class ProcessPropertyEnum { PROCESSID, EXECUTABLEPATH, COMMANDLINE }
    data class BrowserProcess(val pid: Long, val port: Int)

    private val queries = Executors.newSingleThreadExecutor { action ->
        Thread(action, "BattleNetAuth process query").apply { isDaemon = true }
    }

    fun identity(pid: Int): String {
        if (pid <= 0) AuthTransport.fail("INVALID_PROCESS")
        val kernel = Kernel32.INSTANCE
        val process = kernel.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, pid)
            ?: AuthTransport.fail("CLIENT_NOT_RUNNING")
        try {
            val path = CharArray(32768)
            val length = IntByReference(path.size)
            val exitCode = IntByReference()
            val created = FILETIME()
            if (!kernel.QueryFullProcessImageName(process, 0, path, length) ||
                !Path.of(Native.toString(path)).fileName.toString().equals("Battle.net.exe", true) ||
                !kernel.GetExitCodeProcess(process, exitCode) || exitCode.value != WinNT.STILL_ACTIVE ||
                !kernel.GetProcessTimes(process, created, FILETIME(), FILETIME(), FILETIME()))
                AuthTransport.fail("CLIENT_NOT_RUNNING")
            return created.dwHighDateTime.toUInt().toString() + ":" + created.dwLowDateTime.toUInt()
        } finally {
            kernel.CloseHandle(process)
        }
    }

    fun browser(executable: String, directory: Path): BrowserProcess? = queries.submit<BrowserProcess?> {
        COMUtils.checkRC(Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED))
        try {
            val name = Path.of(executable).fileName.toString().replace("\\", "\\\\").replace("'", "\\'")
            val result = WmiQuery("Win32_Process WHERE Name='$name'", ProcessPropertyEnum::class.java).execute(5000)
            val matches = (0 until result.resultCount).mapNotNull { row ->
                val image = result.getValue(ProcessPropertyEnum.EXECUTABLEPATH, row) as? String ?: return@mapNotNull null
                if (!Path.of(image).normalize().toString().equals(Path.of(executable).normalize().toString(), true))
                    return@mapNotNull null
                val command = result.getValue(ProcessPropertyEnum.COMMANDLINE, row) as? String ?: return@mapNotNull null
                val port = browserPort(Shell32Util.CommandLineToArgv(command).toList(), directory) ?: return@mapNotNull null
                val pid = (result.getValue(ProcessPropertyEnum.PROCESSID, row) as Number).toLong()
                BrowserProcess(pid, port)
            }
            val size = IntByReference()
            val ip = IPHlpAPI.INSTANCE
            val tableClass = IPHlpAPI.TCP_TABLE_CLASS.TCP_TABLE_OWNER_PID_LISTENER
            if (ip.GetExtendedTcpTable(null, size, false, IPHlpAPI.AF_INET, tableClass, 0) != 122 || size.value <= 0)
                AuthTransport.fail("BROWSER_PROCESS_QUERY_FAILED")
            Memory(size.value.toLong()).use { buffer ->
                if (ip.GetExtendedTcpTable(buffer, size, false, IPHlpAPI.AF_INET, tableClass, 0) != 0)
                    AuthTransport.fail("BROWSER_PROCESS_QUERY_FAILED")
                val listeners = IPHlpAPI.MIB_TCPTABLE_OWNER_PID(buffer).table
                matches.singleOrNull { process -> listeners.any { listener ->
                    listener.dwOwningPid.toLong() == process.pid &&
                        ((listener.dwLocalPort and 0xff) shl 8 or ((listener.dwLocalPort ushr 8) and 0xff)) == process.port
                } }
            }
        } finally {
            Ole32.INSTANCE.CoUninitialize()
        }
    }.get()

    internal fun browserPort(arguments: List<String>, directory: Path): Int? {
        if (arguments.any { it.startsWith("--type=") || it == "-contentproc" }) return null
        var profile: String? = null
        var port: Int? = null
        var index = 1
        while (index < arguments.size) {
            val argument = arguments[index++]
            when {
                argument.startsWith("--user-data-dir=") -> profile = argument.substringAfter('=')
                argument in listOf("--user-data-dir", "--profile", "-profile") -> profile = arguments.getOrNull(index++)
                argument.startsWith("--remote-debugging-port=") -> port = argument.substringAfter('=').toIntOrNull()
                argument == "--remote-debugging-port" -> port = arguments.getOrNull(index++)?.toIntOrNull()
            }
        }
        if (profile == null || !Path.of(profile).normalize().toString().equals(directory.normalize().toString(), true)) return null
        return port?.takeIf { it in 1..65535 }
    }
}
