package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.dll.CSystemDll
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * @author 肖嘉威
 * @date 2025/4/15 23:27
 */
object InjectUtil {
    /**
     * 按进程创建时间加载 DLL，并使用内容摘要区分临时副本。
     */
    fun execInjectPid(injector: File, dll: File, pid: Int, executable: String, identity: String) {
        execInjectPid(injector, dll, pid, executable, identity, emptyList(), emptyList())
    }

    fun execInjectPid(
        injector: File,
        dll: File,
        pid: Int,
        executable: String,
        identity: String,
        dependencies: List<File>,
        runtimeFiles: List<File>,
    ) {
        val prepared = prepareBundle(dll, dependencies, runtimeFiles)
        val child =
            ProcessBuilder(injector.absolutePath, "--pid", pid.toString(), prepared.toString(), executable, identity)
                .redirectErrorStream(true).start()
        val output = CompletableFuture<String>()
        val reader = Thread.ofVirtual().start {
            try {
                output.complete(child.inputStream.use { it.readNBytes(4096).toString(Charsets.UTF_8).trim() })
            } catch (error: Exception) {
                output.completeExceptionally(error)
            }
        }
        try {
            if (!child.waitFor(15, TimeUnit.SECONDS)) throw IOException("DLL 加载超时，请重启目标程序")
            val diagnostic = output.get(2, TimeUnit.SECONDS)
            if (child.exitValue() != 0) throw IOException("DLL 加载失败：$diagnostic")
        } finally {
            if (child.isAlive) child.destroyForcibly()
            reader.interrupt()
        }
    }

    internal fun bundleDirectory(dll: File, dependencies: List<File>): Path {
        val digest = MessageDigest.getInstance("SHA-256")
        (listOf(dll) + dependencies.sortedBy { it.name }).forEach { file ->
            digest.update(file.name.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            digest.update(Files.readAllBytes(file.toPath()))
        }
        val hash = HexFormat.of().formatHex(digest.digest())
        return Path.of(System.getProperty("java.io.tmpdir"), "hs-native", hash)
    }

    private fun prepareBundle(dll: File, dependencies: List<File>, runtimeFiles: List<File>): Path {
        val directory = bundleDirectory(dll, dependencies)
        Files.createDirectories(directory)
        (listOf(dll) + dependencies).forEach { file ->
            val target = directory.resolve(file.name)
            if (!Files.exists(target)) Files.copy(file.toPath(), target)
        }
        runtimeFiles.forEach { file ->
            Files.copy(file.toPath(), directory.resolve(file.name), StandardCopyOption.REPLACE_EXISTING)
        }
        return directory.resolve(dll.name)
    }

    /**
     * 将注入 DLL 复制到系统临时目录，被占用时复用已有副本。
     */
    private fun prepareDll(dllFile: File): File {
        val tempDll = File(System.getProperty("java.io.tmpdir"), dllFile.name)
        when (FileUtil.checkFileStatus(tempDll.absolutePath)) {
            FileStatusEnum.LOCKED_BY_OTHER_PROCESS -> {
                log.warn { "临时DLL ${tempDll.absolutePath} 正在被占用，跳过覆写" }
            }

            else -> dllFile.copyTo(tempDll, overwrite = true)
        }
        return tempDll
    }

    fun execInject(
        injector: File,
        dllFile: File,
        targetProcessName: String,
    ): Boolean = execInject(injector.absolutePath, dllFile.absolutePath, targetProcessName)

    fun execInject(
        injector: String,
        dllPath: String,
        targetProcessName: String,
    ): Boolean {
        val dllFile = File(dllPath)
        try {
            if (!dllFile.exists()) {
                log.error { "${dllPath}不存在，注入失败" }
                return false
            }
            val tempDll = prepareDll(dllFile)
            val result = CMDUtil.exec(arrayOf(injector, targetProcessName, tempDll.absolutePath))
            if (result.output.contains("completed")) {
                log.info { "注入${dllFile.name}成功" }
                return true
            } else {
                log.error { "注入${dllFile.name}失败：$result" }
                if (!CSystemDll.INSTANCE.isRunAsAdministrator()) {
                    log.error { "请以管理员运行本软件" }
                    SystemUtil.messageError("请以管理员运行本软件")
                }
            }
        } catch (e: IOException) {
            log.error(e) { "注入${dllFile.name}异常" }
        }
        return false
    }
}
