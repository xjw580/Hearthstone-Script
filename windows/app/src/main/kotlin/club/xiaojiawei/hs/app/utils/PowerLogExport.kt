package club.xiaojiawei.hs.app.utils

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** A human-readable export only; never modifies the raw input or feeds the game parser. */
object PowerLogExport {
    fun export(directory: Path): Path {
        val source = directory.resolve("Power.log")
        require(Files.isRegularFile(source)) { "找不到 Power.log：$source" }
        val output = directory.resolve("renew_Power.log")
        val temporary = Files.createTempFile(directory, ".power-export-", ".tmp")
        try {
            Files.newBufferedReader(source, UTF_8).use { reader ->
                Files.newBufferedWriter(temporary, UTF_8).use { writer ->
                    reader.lineSequence().filter { "PowerTaskList" in it }.forEach { line ->
                        writer.write(line.replace("PowerTaskList.Debug", ""))
                        writer.newLine()
                    }
                }
            }
            Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING)
            return output
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
