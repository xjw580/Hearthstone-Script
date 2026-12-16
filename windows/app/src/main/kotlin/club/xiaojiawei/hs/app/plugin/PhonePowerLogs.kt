package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.core.ChannelSource.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * 读取手机炉石会话目录中的对局日志。
 * @author 肖嘉威
 * @date 2026/12/1 12:01
 */
internal class PhonePowerLogs(private val serial: String) {
    private val root = "/sdcard/Android/data"
    private val packages = listOf("com.blizzard.wtcg.hearthstone", "com.blizzard.wtcg.hearthstone.cn.baidu")
    private val session = Regex("Hearthstone_[0-9]{4}(?:_[0-9]{2}){5}")

    private fun shell(command: String) = Adb.execute(listOf("-s", serial, "shell", "-T", command))
        .toString(Charsets.UTF_8).trim()

    fun packagesWithLogs() = packages.filter { shell("if [ -d $root/$it/files/Logs ]; then echo yes; fi") == "yes" }

    fun sessions(pkg: String): List<String> {
        val dir = "$root/$pkg/files/Logs"
        return shell("ls -1 $dir").lineSequence().filter(session::matches).sortedDescending().toList()
    }

    fun path(pkg: String, directory: String?) =
        listOfNotNull("$root/$pkg/files/Logs", directory, "Power.log").joinToString("/")

    fun copy(path: String): Path {
        val file = Files.createTempFile("phone-power-", ".log")
        file.toFile().deleteOnExit()
        try {
            Adb.execute(listOf("-s", serial, "pull", path, file.toString()), 300)
            return file
        } catch (failure: Exception) {
            Files.deleteIfExists(file)
            throw failure
        }
    }

    inner class Live(private val pkg: String) : ChannelSource {
        private var process: Process? = null
        private var fileKey = ""
        private var generation = 0L
        private var offset = 0L
        private var observedSize = 0L
        private var inspectAt = 0L

        override fun read(expected: Cursor?, maxBytes: Int): Chunk {
            val now = System.nanoTime()
            if (now >= inspectAt) {
                inspectAt = now + TimeUnit.SECONDS.toNanos(2)
                val path = path(pkg, sessions(pkg).firstOrNull())
                val stat = shell("if [ -f $path ]; then stat -c '%d:%i %s' $path; fi")
                if (stat.isEmpty()) {
                    close()
                    return Chunk(StatusEnum.UNAVAILABLE, null, 0, 0, 0, byteArrayOf())
                }
                val key = path + stat.substringBefore(' ')
                val size = stat.substringAfter(' ').toLong()
                if (key != fileKey || size < maxOf(offset, observedSize)) {
                    close()
                    generation++
                    fileKey = key
                    offset = 0
                }
                observedSize = size
                if (process?.isAlive != true) {
                    close()
                    process = Adb.start(listOf("-s", serial, "shell", "-T", "tail", "-c", "+${offset + 1}", "-f", path))
                }
            }
            val active = process ?: return Chunk(StatusEnum.UNAVAILABLE, null, 0, 0, 0, byteArrayOf())
            if (!active.isAlive) {
                val reason = active.errorStream.bufferedReader().use { it.readText() }.trim()
                close()
                error(reason.ifEmpty { "手机日志连接已结束" })
            }
            val identity = Identity("$serial/$fileKey", generation)
            if (expected != null && expected.identity != identity)
                return Chunk(StatusEnum.REPLACED, identity, 0, observedSize, 0, byteArrayOf())
            val stream = active.inputStream
            val available = stream.available()
            val end = offset + available
            if (maxBytes == 0) return Chunk(StatusEnum.EMPTY, identity, 0, maxOf(observedSize, end), offset, byteArrayOf())
            val data = stream.readNBytes(minOf(available, maxBytes))
            val start = offset
            offset += data.size
            return Chunk(if (data.isEmpty()) StatusEnum.EMPTY else StatusEnum.DATA, identity, 0, end, start, data)
        }

        override fun close() {
            process?.destroyForcibly()
            process = null
        }
    }
}
