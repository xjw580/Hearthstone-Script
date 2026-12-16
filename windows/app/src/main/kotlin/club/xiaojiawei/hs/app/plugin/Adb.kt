package club.xiaojiawei.hs.app.plugin

import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 访问已授权的 ADB 设备。
 * @author 肖嘉威
 * @date 2026/12/1 12:00
 */
internal object Adb {
    data class Device(val serial: String, val model: String?) {
        override fun toString(): String = model?.let { "$it ($serial)" } ?: serial
    }

    fun devices(): List<String> = listDevices().map(Device::serial)

    fun listDevices(): List<Device> = execute(listOf("devices", "-l")).toString(Charsets.UTF_8).lineSequence()
        .map { it.trim().split(Regex("\\s+")) }
        .filter { it.size >= 2 && it[1] == "device" }
        .map { fields ->
            val model = fields.drop(2).firstOrNull { it.startsWith("model:") }
                ?.removePrefix("model:")?.replace('_', ' ')?.takeIf(String::isNotBlank)
            Device(fields[0], model)
        }
        .toList()

    fun start(arguments: List<String>): Process {
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        val adb = sdk?.let { Path.of(it, "platform-tools", "adb.exe").toString() } ?: "adb.exe"
        return ProcessBuilder(listOf(adb) + arguments).start()
    }

    fun execute(arguments: List<String>, seconds: Long = 15): ByteArray {
        val process = start(arguments)
        try {
            process.outputStream.close()
            val output = CompletableFuture.supplyAsync { process.inputStream.use { it.readBytes() } }
            val errors = CompletableFuture.supplyAsync { process.errorStream.use { it.readBytes() } }
            check(process.waitFor(seconds, TimeUnit.SECONDS)) { "等待 ADB 响应超时" }
            check(process.exitValue() == 0) { errors.get().toString(Charsets.UTF_8).trim() }
            return output.get()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
