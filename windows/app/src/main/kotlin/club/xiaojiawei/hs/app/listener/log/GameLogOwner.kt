package club.xiaojiawei.hs.app.listener.log

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.platform.win32.WinBase.FILETIME
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.nio.file.Path

/**
 * 核对日志文件持有进程与内存日志生产者的身份
 * @author 肖嘉威
 * @date 2026/11/20 21:31
 */
internal data class GameLogOwner(val pid: Int, val created: Long) {
    fun holds(file: Path): Boolean {
        val session = IntByReference()
        if (manager.RmStartSession(session, 0, CharArray(33)) != WinError.ERROR_SUCCESS) return false
        try {
            val files = arrayOf(WString(file.toAbsolutePath().toString()))
            if (manager.RmRegisterResources(session.value, 1, files, 0, null, 0, null) != WinError.ERROR_SUCCESS) return false
            val needed = IntByReference()
            val count = IntByReference()
            val reason = IntByReference()
            var entries: Array<ProcessInfo>? = null
            while (true) {
                when (manager.RmGetList(session.value, needed, count, entries, reason)) {
                    WinError.ERROR_SUCCESS -> return (0 until count.value).any { i ->
                        val info = entries!![i]
                        info.pid == pid && info.started.toDWordLong().toLong() == created
                    }
                    WinError.ERROR_MORE_DATA -> {
                        count.value = needed.value
                        @Suppress("UNCHECKED_CAST")
                        entries = ProcessInfo().toArray(count.value) as Array<ProcessInfo>
                    }
                    else -> return false
                }
            }
        } finally {
            manager.RmEndSession(session.value)
        }
    }

    @Structure.FieldOrder("pid", "started", "appName", "serviceName", "appType", "status", "session", "restartable")
    class ProcessInfo : Structure() {
        @JvmField var pid = 0
        @JvmField var started = FILETIME()
        @JvmField var appName = CharArray(256)
        @JvmField var serviceName = CharArray(64)
        @JvmField var appType = 0
        @JvmField var status = 0
        @JvmField var session = 0
        @JvmField var restartable = 0
    }

    private interface RestartManager : StdCallLibrary {
        fun RmStartSession(session: IntByReference, flags: Int, key: CharArray): Int
        fun RmRegisterResources(
            session: Int, fileCount: Int, files: Array<WString>, appCount: Int,
            apps: Pointer?, serviceCount: Int, services: Pointer?
        ): Int
        fun RmGetList(
            session: Int, needed: IntByReference, count: IntByReference,
            entries: Array<ProcessInfo>?, reason: IntByReference
        ): Int
        fun RmEndSession(session: Int): Int
    }

    companion object {
        private val manager by lazy { Native.load("Rstrtmgr", RestartManager::class.java) }

        fun currentGame(): GameLogOwner? {
            val pid = NativeMemoryChannelSource.gameProcessId()
            if (pid <= 0) return null
            val kernel = Kernel32.INSTANCE
            val process = kernel.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, pid) ?: return null
            try {
                val created = FILETIME()
                if (!kernel.GetProcessTimes(process, created, FILETIME(), FILETIME(), FILETIME())) return null
                return GameLogOwner(pid, created.toDWordLong().toLong())
            } finally {
                kernel.CloseHandle(process)
            }
        }

        fun fromSession(session: String): GameLogOwner? {
            val fields = session.split(':')
            if (fields.size != 4) return null
            val pid = fields[0].toIntOrNull() ?: return null
            val created = fields[1].toLongOrNull() ?: return null
            return GameLogOwner(pid, created)
        }
    }
}
