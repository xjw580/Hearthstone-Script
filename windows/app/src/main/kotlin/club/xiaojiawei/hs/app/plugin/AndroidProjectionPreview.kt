package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.core.ProjectionPreview
import club.xiaojiawei.hs.core.ProjectionPreview.ControlStatusEnum
import javafx.scene.image.Image
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CancellationException

/**
 * 通过选定设备的 ADB 转发读取已授权的安卓投影画面。
 * @author 肖嘉威
 * @date 2026/12/5 11:36
 */
internal class AndroidProjectionPreview(private val serial: String) : Closeable {
    data class Frame(val image: Image, val controlStatus: ControlStatusEnum, val controlToken: Long?)

    private val socket = Socket()
    private val exchange = Any()
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream

    override fun close() = socket.close()

    fun receive(active: () -> Boolean, show: (Frame?) -> Unit) {
        if (!active()) return
        val port =
            Adb.execute(listOf("-s", serial, "forward", "tcp:0", "localabstract:${ProjectionPreview.SOCKET_NAME}"))
                .toString(Charsets.UTF_8).trim().toInt()
        try {
            if (!active()) return
            socket.connect(InetSocketAddress("127.0.0.1", port), 2000)
            socket.tcpNoDelay = true
            socket.soTimeout = 5000
            input = DataInputStream(socket.getInputStream().buffered())
            output = DataOutputStream(socket.getOutputStream().buffered())
            var previous: Frame? = null
            while (active()) {
                val frame = synchronized(exchange) {
                    output.writeByte(ProjectionPreview.READ_FRAME)
                    output.flush()
                    val status = ControlStatusEnum.valueOf(input.readUTF())
                    val token = if (status == ControlStatusEnum.READY) input.readLong() else null
                    val image = when (val size = input.readInt()) {
                        ProjectionPreview.NO_FRAME -> null
                        ProjectionPreview.UNCHANGED -> checkNotNull(previous).image
                        else -> {
                            if (size !in 1..64 * 1024 * 1024) throw IOException("无效的投影帧长度：$size")
                            val bytes = ByteArray(size)
                            input.readFully(bytes)
                            Image(bytes.inputStream()).also {
                                if (it.isError) throw IOException("无法解码投影画面", it.exception)
                            }
                        }
                    }
                    image?.let { Frame(it, status, token) }
                }
                if (frame == null || frame != previous) show(frame)
                previous = frame
                Thread.sleep(8)
            }
        } finally {
            try {
                close()
            } finally {
                try {
                    Adb.execute(listOf("-s", serial, "forward", "--remove", "tcp:$port"))
                } catch (failure: Exception) {
                    log.debug(failure) { "释放投影预览转发失败" }
                }
            }
        }
    }

    fun touch(token: Long, from: Pixel, to: Pixel, active: () -> Boolean) {
        val error = synchronized(exchange) {
            if (!active() || socket.isClosed) throw CancellationException()
            try {
                output.writeByte(ProjectionPreview.TOUCH)
                output.writeLong(token)
                output.writeInt(from.x)
                output.writeInt(from.y)
                output.writeInt(to.x)
                output.writeInt(to.y)
                output.flush()
                input.readUTF()
            } catch (failure: IOException) {
                try {
                    close()
                } catch (closing: IOException) {
                    failure.addSuppressed(closing)
                }
                throw failure
            }
        }
        check(error.isEmpty()) { error }
    }
}
