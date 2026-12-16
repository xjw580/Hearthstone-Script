package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.core.ChannelSource.*
import club.xiaojiawei.hs.core.PowerLogForwarding
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * 通过选定手机的 ADB 转发连接读取内存日志。
 * @author 肖嘉威
 * @date 2026/12/1 12:26
 */
internal class PhoneMemoryLogs(private val serial: String) : ChannelSource {
    private var port: Int? = null
    private var socket: Socket? = null
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream
    private var retryAt = 0L
    var waiting = "等待手机内存日志"
        private set

    override fun read(expected: Cursor?, maxBytes: Int): Chunk {
        if (socket == null && System.nanoTime() < retryAt) return unavailable()
        try {
            if (socket == null) connect()
            val chunk = PowerLogForwarding.read(input, output, expected, maxBytes)
            waiting = "等待手机内存日志"
            return chunk
        } catch (failure: Exception) {
            close()
            retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            waiting = "请确认手机已连接并开启内存日志转发：${failure.localizedMessage ?: "连接已断开"}"
            return unavailable()
        }
    }

    private fun unavailable() = Chunk(StatusEnum.UNAVAILABLE, null, 0, 0, 0, byteArrayOf())

    private fun connect() {
        val localPort =
            Adb.execute(listOf("-s", serial, "forward", "tcp:0", "localabstract:${PowerLogForwarding.SOCKET_NAME}"))
                .toString(Charsets.UTF_8).trim().toInt()
        port = localPort
        val connection = Socket()
        socket = connection
        connection.connect(InetSocketAddress("127.0.0.1", localPort), 2000)
        connection.soTimeout = 3000
        connection.tcpNoDelay = true
        input = DataInputStream(connection.getInputStream().buffered())
        output = DataOutputStream(connection.getOutputStream().buffered())
    }

    override fun close() {
        try {
            socket?.close()
        } finally {
            socket = null
            val localPort = port
            port = null
            if (localPort != null) {
                try {
                    Adb.execute(listOf("-s", serial, "forward", "--remove", "tcp:$localPort"))
                } catch (failure: Exception) {
                    System.getLogger("PhoneMemoryLogs").log(System.Logger.Level.WARNING, "释放 ADB 转发失败", failure)
                }
            }
        }
    }
}
